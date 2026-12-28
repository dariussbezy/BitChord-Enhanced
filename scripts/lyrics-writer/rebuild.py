"""Makes the model that writes lyrics from Whisper as sherpa-onnx publishes it.

    python3 rebuild.py <encoder.int8.onnx> <decoder.int8.onnx> <out-prefix>

The weights are OpenAI's (MIT), quantized by k2-fsa (Apache-2.0), and stay as
they are but for one table. What changes is the decoder's graph: the published
one carries a cache of fixed length that every word copied whole, several times
over, and took five times as long for it. Here the cache grows by a word at a
time, and the singing it listens to comes laid out for it. The table of words is
kept in 8 bits as well, a quarter of its size.

Writes <prefix>-encoder.rten and <prefix>-decoder.rten, a format that is read by
the page as it is used.
"""
import subprocess, sys
import numpy as np
import onnx
from onnx import helper as h, numpy_helper as nh, TensorProto as T

encoder, decoder, prefix = sys.argv[1:4]
source = onnx.load(decoder).graph
weights = {i.name: i for i in source.initializer}
made_by = {o: n for n in source.node for o in n.output}
used_by = {}
for node in source.node:
    for name in node.input:
        used_by.setdefault(name, []).append(node)

nodes, kept = [], {}


def const(name, value):
    kept[name] = nh.from_array(np.asarray(value), name)
    return name


def op(kind, inputs, out, outputs=None, **attributes):
    nodes.append(h.make_node(kind, inputs, outputs or [out], name=out, **attributes))
    return out


def keep(name):
    kept[name] = weights[name]
    return name


def quantized(node, x, out):
    """x times the weights of `node`, with whatever is added after it."""
    _, table, _, zero = node.input
    cast = used_by[node.output[0]][0]
    scaled = used_by[cast.output[0]][0]
    scale = made_by[next(i for i in scaled.input if i != cast.output[0])].input[1]
    bias = [i for n in used_by[scaled.output[0]] if n.op_type == "Add" for i in n.input if i in weights]
    op("DynamicQuantizeLinear", [x], out + "/quantize", [out + "/q", out + "/s", out + "/z"])
    op("MatMulInteger", [out + "/q", keep(table), out + "/z", keep(zero)], out + "/product")
    op("Cast", [out + "/product"], out + "/float", to=T.FLOAT)
    op("Mul", [out + "/s", keep(scale)], out + "/scale")
    y = op("Mul", [out + "/float", out + "/scale"], out + "/scaled")
    return op("Add", [y, keep(bias[0])], out + "/sum") if bias else y


def normal(name, x, out):
    return op("LayerNormalization", [x, keep(name + ".weight"), keep(name + ".bias")], out, axis=-1, epsilon=1e-5)


tables = [n for n in source.node if n.op_type == "MatMulInteger"]
assert len(tables) % 8 == 0
layers = len(tables) // 8
words = nh.to_array(weights["textDecoder.token_embedding.weight"])
vocabulary, width = words.shape
heads = width // 64

# The table of words, for looking one up and for telling which comes next.
low, high = np.minimum(words.min(1), 0), np.maximum(words.max(1), 0)
step = np.maximum((high - low) / 255, 1e-8).astype(np.float32)
zero = np.clip(np.round(-low / step), 0, 255).astype(np.uint8)
small = np.clip(np.round(words / step[:, None]) + zero[:, None], 0, 255).astype(np.uint8).T.copy()
const("words", small), const("words/step", step), const("words/zero", zero)

tokens = op("Reshape", ["token", const("one", np.array([1], np.int64))], "token/flat")
row = op("Cast", [op("Gather", ["words", tokens], "word/row", axis=1)], "word/row/float", to=T.FLOAT)
off = op("Cast", [op("Gather", ["words/zero", tokens], "word/zero", axis=0)], "word/zero/float", to=T.FLOAT)
x = op("Mul", [op("Sub", [row, off], "word/centred"), op("Gather", ["words/step", tokens], "word/step", axis=0)], "word/value")
x = op("Reshape", [x, const("shape/word", np.array([1, 1, width], np.int64))], "word")
place = op("Gather", [keep("textDecoder.positional_embedding"), op("Reshape", ["place", "one"], "place/flat")], "place/row", axis=0)
x = op("Add", [x, place], "start")

split = const("shape/split", np.array([1, -1, heads, 64], np.int64))
join = const("shape/join", np.array([1, 1, width], np.int64))
root = const("root", np.array(0.125, np.float32))


def parted(x, out):
    return op("Transpose", [op("Reshape", [x, split], out + "/split")], out, perm=[0, 2, 1, 3])


def attend(q, turned, v, out):
    share = op("Softmax", [op("Mul", [op("MatMul", [q, turned], out + "/match"), root], out + "/scaled")], out + "/share", axis=-1)
    heard = op("Transpose", [op("MatMul", [share, v], out + "/heard")], out + "/heard/turned", perm=[0, 2, 1, 3])
    return op("Reshape", [heard, join], out)


inputs = [h.make_tensor_value_info("token", T.INT32, [1]), h.make_tensor_value_info("place", T.INT32, [1])]
outputs = [h.make_tensor_value_info("logits", T.FLOAT, [1, 1, vocabulary])]
for i in range(layers):
    query, key, value, out, query1, out1, first, second = tables[8 * i:8 * i + 8]
    n, name = f"{i}", f"textDecoder.blocks.{i}"
    a = normal(name + ".attn_ln", x, n + "/attn_ln")
    q = parted(quantized(query, a, n + "/query"), n + "/q")
    # Keys are kept turned, as they are used: [1, heads, 64, words].
    k = op("Transpose", [parted(quantized(key, a, n + "/key"), n + "/k")], n + "/k/turned", perm=[0, 1, 3, 2])
    v = parted(quantized(value, a, n + "/value"), n + "/v")
    k = op("Concat", [f"keys{i}", k], f"new_keys{i}", axis=3)
    v = op("Concat", [f"values{i}", v], f"new_values{i}", axis=2)
    x = op("Add", [x, quantized(out, attend(q, k, v, n + "/self"), n + "/out")], n + "/after_self")
    c = normal(name + ".cross_attn_ln", x, n + "/cross_attn_ln")
    q = parted(quantized(query1, c, n + "/query1"), n + "/q1")
    x = op("Add", [x, quantized(out1, attend(q, f"song_keys{i}", f"song_values{i}", n + "/cross"), n + "/out1")], n + "/after_cross")
    m = normal(name + ".mlp_ln", x, n + "/mlp_ln")
    m = op("Gelu", [quantized(first, m, n + "/first")], n + "/gelu")
    x = op("Add", [x, quantized(second, m, n + "/second")], n + "/after_mlp")
    for kind, shape in (("keys", [1, heads, 64, f"said"]), ("values", [1, heads, "said", 64]),
                        ("song_keys", [1, heads, 64, 1500]), ("song_values", [1, heads, 1500, 64])):
        inputs.append(h.make_tensor_value_info(f"{kind}{i}", T.FLOAT, shape))
    outputs.append(h.make_tensor_value_info(f"new_keys{i}", T.FLOAT, [1, heads, 64, "said_now"]))
    outputs.append(h.make_tensor_value_info(f"new_values{i}", T.FLOAT, [1, heads, "said_now", 64]))
x = normal("textDecoder.ln", x, "ln")
op("DynamicQuantizeLinear", [x], "last/quantize", ["last/q", "last/s", "last/z"])
op("MatMulInteger", ["last/q", "words", "last/z", "words/zero"], "last/product")
op("Mul", [op("Cast", ["last/product"], "last/float", to=T.FLOAT), op("Mul", ["last/s", "words/step"], "last/scale")], "logits")

graph = h.make_graph(nodes, "write", inputs, outputs, list(kept.values()))
model = h.make_model(graph, opset_imports=[h.make_opsetid("", 20)], producer_name="bitchord")
model.ir_version = 9
onnx.checker.check_model(model)
onnx.save(model, prefix + "-decoder.onnx")
for path, part in ((encoder, "encoder"), (prefix + "-decoder.onnx", "decoder")):
    subprocess.run([sys.executable, "-c", "from rten_convert.converter import main; main()", path, f"{prefix}-{part}.rten"], check=True)

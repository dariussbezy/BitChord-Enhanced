"""Makes the model that hears where the words of a lyric are sung, for Android.

    python3 rebuild.py <model.int8.onnx> <tokens.txt> <out.rten>

The weights are Meta's Omnilingual ASR CTC 300M v2 (Apache-2.0), the same the
iPhone listens with, quantized to 8 bits and exported by k2-fsa (Apache-2.0).
They stay as they are. What changes is the graph around them: the published one
works out its own shapes at every step and answers for all 10,288 letters. Here
it comes in three parts that are run by themselves, which keeps the memory of a
phone out of it:

    sound   -> heard    the first layers, a few seconds at a time
    heard   -> said     the encoder, over the whole window
    said    -> letters  for the letters asked for only

The letters themselves go along as `alphabet`, one to a line.
"""
import subprocess, sys
import numpy as np
import onnx
from onnx import helper as h, numpy_helper as nh, TensorProto as T

source, tokens, out = sys.argv[1:4]
graph = onnx.load(source).graph
weights = {i.name: i for i in graph.initializer}
DIM, HEADS, LAYERS = 1024, 16, 24
STRIDES = [5, 2, 2, 2, 2, 2, 2]

nodes, kept = [], {}


def keep(name, array):
    kept[name] = nh.from_array(np.asarray(array), name)
    return name


def node(op, inputs, output, **attributes):
    nodes.append(h.make_node(op, inputs, [output], **attributes))
    return output


def given(name):
    return keep(name, nh.to_array(weights[name]))


# The products with a table come in the order they are used.
products = [n for n in graph.node if n.op_type == "MatMulInteger"]
assert len(products) == 2 + 6 * LAYERS
made_by = {o: n for n in graph.node for o in n.output}
used_by = {}
for n in graph.node:
    for i in n.input:
        used_by.setdefault(i, []).append(n)


def table(product, name):
    """The 8 bits of a table as signed ones, its scale and its zero."""
    values, zero = nh.to_array(weights[product.input[1]]), nh.to_array(weights[product.input[3]])
    if values.dtype == np.uint8:
        values, zero = (values.astype(np.int16) - 128).astype(np.int8), (zero.astype(np.int16) - 128).astype(np.int8)
    cast = used_by[product.output[0]][0]
    mul = used_by[cast.output[0]][0]
    scales = made_by[next(i for i in mul.input if i != cast.output[0])]
    scale = nh.to_array(weights[next(i for i in scales.input if i in weights)])
    add = used_by[mul.output[0]][0]
    bias = nh.to_array(weights[next(i for i in add.input if i in weights)])
    return keep(name + ".table", values), keep(name + ".scale", scale), keep(name + ".zero", zero), keep(name + ".bias", bias)


def quantized(x):
    if x + ".q" not in quantized.done:
        nodes.append(h.make_node("DynamicQuantizeLinear", [x], [x + ".q", x + ".s", x + ".z"]))
        quantized.done.add(x + ".q")
    return x + ".q", x + ".s", x + ".z"


quantized.done = set()


def linear(x, name, parts):
    values, scale, zero, bias = parts
    q, s, z = quantized(x)
    y = node("MatMulInteger", [q, values, z, zero], name + ".i")
    y = node("Cast", [y], name + ".f", to=T.FLOAT)
    y = node("Mul", [y, node("Mul", [s, scale], name + ".by")], name + ".m")
    return node("Add", [y, bias], name + ".o")


def norm(x, name, weight, bias=None):
    if bias is None:
        weight, bias = weight + ".weight", weight + ".bias"
    return node("LayerNormalization", [x, given(weight), given(bias)], name, axis=-1, epsilon=1e-5)


front = "model.encoder_frontend."
x = "sound"
convs = [n for n in graph.node if n.op_type == "Conv"]
assert len(convs) == 8
for i, stride in enumerate(STRIDES):
    where = f"/model/feature_extractor/layers/layers.{i}/layer_norm/"
    scaled, moved = made_by[where + "Mul_output_0"], made_by[where + "Add_1_output_0"]
    inputs = [x] + [given(name) for name in convs[i].input[1:]]
    x = node("Conv", inputs, f"c{i}", strides=[stride], pads=[0, 0], dilations=[1])
    x = node("Transpose", [x], f"c{i}.t", perm=[0, 2, 1])
    x = norm(x, f"c{i}.n", *(next(v for v in n.input if v in weights) for n in (scaled, moved)))
    x = node("Gelu", [x], f"c{i}.g" if i + 1 < len(STRIDES) else "heard")
    if i + 1 < len(STRIDES):
        x = node("Transpose", [x], f"c{i}.b", perm=[0, 2, 1])

x = norm("heard", "p.n", front + "post_extract_layer_norm")
x = linear(x, "p", table(products[0], "p"))
y = node("Transpose", [x], "p.t", perm=[0, 2, 1])
y = node("Conv", [y] + [given(name) for name in convs[7].input[1:]], "pos", pads=[64, 64], group=16, strides=[1], dilations=[1])
y = node("Slice", [y, keep("zero", np.array([0])), keep("last", np.array([-1])), keep("along", np.array([2]))], "pos.s")
y = node("Transpose", [node("Gelu", [y], "pos.g")], "pos.t", perm=[0, 2, 1])
x = node("Add", [x, y], "in")
apart = keep("apart", np.array([1, -1, HEADS, DIM // HEADS]))
together = keep("together", np.array([1, -1, DIM]))
less = keep("less", np.array((DIM // HEADS) ** -0.5, np.float32))
for i in range(LAYERS):
    base, name = f"model.encoder.layers.{i}.", f"l{i}"
    parts = products[1 + 6 * i: 7 + 6 * i]
    n = norm(x, name + ".n", base + "self_attn_layer_norm")
    # Told apart by what is added to them, whatever order they are written in.
    by = {}
    for product in parts:
        cast = used_by[product.output[0]][0]
        add = used_by[used_by[cast.output[0]][0].output[0]][0]
        by[next(v for v in add.input if v in weights)[len(base):]] = product
    def part(which):
        y = linear(n, f"{name}.{which}", table(by[f"self_attn.{which}_proj.bias"], f"{name}.{which}"))
        return node("Reshape", [y, apart], f"{name}.{which}.r")
    q = node("Transpose", [part("q")], name + ".q.t", perm=[0, 2, 1, 3])
    k = node("Transpose", [part("k")], name + ".k.t", perm=[0, 2, 3, 1])
    v = node("Transpose", [part("v")], name + ".v.t", perm=[0, 2, 1, 3])
    a = node("Mul", [node("MatMul", [q, k], name + ".a"), less], name + ".a.s")
    a = node("MatMul", [node("Softmax", [a], name + ".a.p", axis=-1), v], name + ".h")
    a = node("Reshape", [node("Transpose", [a], name + ".h.t", perm=[0, 2, 1, 3]), together], name + ".h.r")
    left = [key for key in by if key not in ("self_attn.q_proj.bias", "self_attn.k_proj.bias", "self_attn.v_proj.bias")]
    o = next(key for key in left if key.startswith("self_attn."))
    first, second = [key for key in by if key.startswith("ffn.")]
    x = node("Add", [x, linear(a, name + ".o", table(by[o], name + ".o"))], name + ".1")
    n = norm(x, name + ".n2", base + "ffn_layer_norm")
    y = node("Gelu", [linear(n, name + ".w", table(by[first], name + ".w"))], name + ".g")
    x = node("Add", [x, linear(y, name + ".e", table(by[second], name + ".e"))], name + ".2")
norm(x, "said", "model.encoder.layer_norm")

values, scale, zero, bias = table(products[-1], "head")
some = node("Gather", [values, "columns"], "head.some", axis=1)
some_bias = node("Gather", [bias, "columns"], "head.bias.some", axis=0)
assert nh.to_array(kept[scale]).size == 1 and nh.to_array(kept[zero]).size == 1
q, s, z = quantized("said")
y = node("Cast", [node("MatMulInteger", [q, some, z, zero], "head.i")], "head.f", to=T.FLOAT)
y = node("Mul", [y, node("Mul", [s, scale], "head.by")], "head.m")
node("Add", [y, some_bias], "letters")

names = [line.rsplit(" ", 1)[0] for line in open(tokens, encoding="utf-8").read().split("\n") if line]
assert len(names) == nh.to_array(kept["head.table"]).shape[1] and not any("\n" in n for n in names)
node("Identity", [keep("names", np.array([ord(c) for c in "\n".join(names)], np.int32))], "alphabet")

unused = set(weights) - {n for p in products for n in p.input} - set(kept)
print("not taken over:", sorted(n for n in unused if not n.endswith(("_scale", "_zero_point", ".bias"))) or "nothing")
f = h.make_graph(
    nodes, "ear",
    [h.make_tensor_value_info("sound", T.FLOAT, [1, 1, "samples"]), h.make_tensor_value_info("columns", T.INT32, ["asked"])],
    [h.make_tensor_value_info("letters", T.FLOAT, [1, "frames", "asked"]), h.make_tensor_value_info("alphabet", T.INT32, [None])],
    list(kept.values()))
model = h.make_model(f, opset_imports=[h.make_opsetid("", 20)], ir_version=9)
onnx.save(model, out + ".onnx")
subprocess.run(["rten-convert", out + ".onnx", out], check=True)

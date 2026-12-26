The models BitChord Enhanced downloads when a feature needs them. This is not a version of the app.

| File | Used for | From | Licence |
|---|---|---|---|
| `beat_this_full_int8.onnx` | Finding the beat | [Beat This!](https://github.com/CPJKU/beat_this), CPJKU | MIT |
| `beat_this_final0_coreml.aar` | The same, on the Neural Engine | [Beat This!](https://github.com/CPJKU/beat_this), CPJKU | MIT |
| `vocals_umxhq_int8.onnx` | Knowing where somebody sings | [open-unmix](https://github.com/sigsep/open-unmix-pytorch), Inria | MIT |
| `model_stems_scnet_q8.onnx` | Karaoke | [SCNet](https://github.com/starrytong/SCNet), exported by demixr | MIT |
| `lyric_timing.aar` | Word timing | [Omnilingual ASR](https://github.com/facebookresearch/omnilingual-asr), Meta | Apache-2.0 |

The files are byte for byte those published by [BitChord for Apple](https://github.com/bagumamartin/BitChord) and [BitChord](https://github.com/kushagrasinghx/BitChord). The app checks the size and SHA-256 of each, listed in `SHA256SUMS.txt`. The licences and what was changed from the originals are in `LICENSES.txt`.

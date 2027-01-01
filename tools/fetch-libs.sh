#!/bin/bash
# Downloads the speech library and the English speech model. They are too large for this repository,
# so they are fetched once from the public releases of sherpa-onnx (Apache 2.0) and checked.
set -e
cd "$(dirname "$0")/.."; B=https://github.com/k2-fsa/sherpa-onnx/releases/download; T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
get() { curl -fsSL -o "$T/f" "$B/$1"; echo "$2  $T/f" | sha256sum -c --quiet; }
mkdir -p app/libs app/src/main/assets/speech/en
if [ ! -f app/libs/sherpa-onnx.aar ]; then get v1.13.8/sherpa-onnx-static-link-onnxruntime-1.13.8.aar b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471; mv "$T/f" app/libs/sherpa-onnx.aar; fi
if [ ! -f app/src/main/assets/speech/silero_vad.onnx ]; then get asr-models/silero_vad.onnx 9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6; mv "$T/f" app/src/main/assets/speech/silero_vad.onnx; fi
if [ ! -f app/src/main/assets/speech/en/tokens.txt ]; then
  get asr-models/sherpa-onnx-moonshine-tiny-en-int8.tar.bz2 d5fe6ec4334fef36255b2a4010412cad4c007e33103fec62fb5d17cad88086f2; tar xjf "$T/f" -C "$T"
  for f in LICENSE preprocess.onnx encode.int8.onnx uncached_decode.int8.onnx cached_decode.int8.onnx tokens.txt; do mv "$T"/sherpa-onnx-moonshine-tiny-en-int8/$f app/src/main/assets/speech/en/; done
fi
echo "Libraries and models are in place."

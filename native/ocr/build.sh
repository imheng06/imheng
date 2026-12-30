#!/bin/bash
# Builds libmynotes_ocr.so for phones (arm64) and emulators (x86_64) from the public sources of
# Tesseract 5.5.1 and Leptonica 1.85.0. Needs the Android NDK and CMake.
# usage: NDK=/path/to/ndk CMAKE=/path/to/cmake/bin WORK=/tmp/ocr native/ocr/build.sh
set -e
HERE=$(cd "$(dirname "$0")" && pwd); W=${WORK:-/tmp/ocr}; mkdir -p "$W"; cd "$W"
[ -d tesseract ] || git clone -q --depth 1 -b 5.5.1 https://github.com/tesseract-ocr/tesseract.git
[ -d leptonica ] || git clone -q --depth 1 -b 1.85.0 https://github.com/DanBloomberg/leptonica.git
for ABI in arm64-v8a x86_64; do
  I=$W/install-$ABI
  C="-G Ninja -DCMAKE_MAKE_PROGRAM=$CMAKE/ninja -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-33 -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DCMAKE_INSTALL_PREFIX=$I -DCMAKE_FIND_ROOT_PATH=$I -DCMAKE_FIND_ROOT_PATH_MODE_PACKAGE=BOTH"
  F="-ffunction-sections -fdata-sections -fvisibility=hidden"
  "$CMAKE/cmake" -S leptonica -B lept-$ABI $C -DCMAKE_C_FLAGS="$F" -DENABLE_ZLIB=OFF -DENABLE_PNG=OFF -DENABLE_GIF=OFF -DENABLE_JPEG=OFF -DENABLE_TIFF=OFF -DENABLE_WEBP=OFF -DENABLE_OPENJPEG=OFF -DBUILD_PROG=OFF > lept-$ABI.log
  "$CMAKE/cmake" --build lept-$ABI --target install >> lept-$ABI.log
  # Tesseract asks for a helper that only 32-bit phones need. An empty stand-in satisfies it.
  mkdir -p $I/lib/cmake/CpuFeaturesNdkCompat; echo 'if(NOT TARGET CpuFeatures::ndk_compat)
  add_library(CpuFeatures::ndk_compat INTERFACE IMPORTED)
endif()' > $I/lib/cmake/CpuFeaturesNdkCompat/CpuFeaturesNdkCompatConfig.cmake
  "$CMAKE/cmake" -S tesseract -B tess-$ABI $C -DCMAKE_CXX_FLAGS="$F" -DLeptonica_DIR=$I/lib/cmake/leptonica -DCpuFeaturesNdkCompat_DIR=$I/lib/cmake/CpuFeaturesNdkCompat -DLEPT_TIFF_RESULT=1 -DLEPT_TIFF_RESULT__TRYRUN_OUTPUT= -DBUILD_TRAINING_TOOLS=OFF -DDISABLE_CURL=ON -DDISABLE_ARCHIVE=ON -DDISABLE_TIFF=ON -DGRAPHICS_DISABLED=ON -DDISABLED_LEGACY_ENGINE=ON -DOPENMP_BUILD=OFF -DENABLE_NATIVE=OFF -DSW_BUILD=OFF -DBUILD_TESTS=OFF > tess-$ABI.log
  "$CMAKE/cmake" --build tess-$ABI --target install >> tess-$ABI.log
  "$CMAKE/cmake" -S "$HERE" -B jni-$ABI $C -DTesseract_DIR=$I/lib/cmake/tesseract -DLeptonica_DIR=$I/lib/cmake/leptonica -DCpuFeaturesNdkCompat_DIR=$I/lib/cmake/CpuFeaturesNdkCompat > jni-$ABI.log
  "$CMAKE/cmake" --build jni-$ABI >> jni-$ABI.log
  mkdir -p "$HERE/../../app/src/main/jniLibs/$ABI"
  "$NDK"/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip -o "$HERE/../../app/src/main/jniLibs/$ABI/libmynotes_ocr.so" jni-$ABI/libmynotes_ocr.so
done
ls -la "$HERE"/../../app/src/main/jniLibs/*

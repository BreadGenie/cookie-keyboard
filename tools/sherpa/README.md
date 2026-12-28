# sherpa-onnx runtime

Cookie runs Parakeet and Cohere Transcribe through sherpa-onnx.

| Part | Source |
| --- | --- |
| Kotlin classes, `libonnxruntime.so` | official `sherpa-onnx-2.0.4.aar` |
| `libsherpa-onnx-jni.so` | `build-native.py`, commit `6c0b71b67` plus `cohere-cache.patch` |

The JNI library is self-built because Cohere Transcribe 2.0 support
([#4481](https://github.com/k2-fsa/sherpa-onnx/pull/4481)) was merged after v2.0.4. When a
later release ships it, pin that AAR in `prepare.py` and `check-apk.py`, and delete
`build-native.py`.

`cohere-cache.patch` sizes the Cohere decoder's self KV cache to the clip. The export fixes
it at 1024 positions (16 MB), which ONNX Runtime copies for every token. The patch relaxes
that dimension in memory while loading; the model file on disk stays as pinned. An export
with another shape loads unchanged, at the old speed. Keep the patch, or upstream it, before
moving to a release AAR.

## Build

Once per checkout, from the repository root, on Linux x86-64. Needs network, `git`, NDK
28.0.13004108 and `sdkmanager "cmake;3.31.6"`:

```sh
export ANDROID_HOME=/path/to/android-sdk
python3 tools/sherpa/build-native.py
```

The pin matches only when the SDK is at `/home/t3code/.local/share/cookie-android/sdk`: the
NDK path is in the debug info, which the linker hashes into the build ID.

The library lands in `.cache/`. Every Gradle build runs `prepare.py`, which checks it and
the AAR against their SHA-256 pins. `check-apk.py <apk>` checks the packaged result.

## Test with real models

`SherpaRealModelTest` runs the engine code on the host. It is skipped unless these are set:

- `LD_LIBRARY_PATH`: a Linux build of the same commit (`libsherpa-onnx-jni.so`, `libonnxruntime.so`)
- `COOKIE_SHERPA_MODELS`: a folder with `parakeet/` and `cohere_transcribe/`, holding the files
  pinned in `ModelCatalog.kt`, plus the derived `bpe.vocab` for Parakeet
- `COOKIE_SHERPA_CLIPS`: `:`-separated 16 kHz mono WAV files with speech at a normal level

#!/usr/bin/env python3
"""Build libsherpa-onnx-jni.so (arm64) from the pinned sherpa-onnx commit.

Needed only until a sherpa-onnx release newer than v2.0.4 ships Cohere Transcribe 2.0
support (k2-fsa/sherpa-onnx#4481). The result lands in .cache/, where prepare.py checks
it against its pin. Kotlin classes and ONNX Runtime still come from the official v2.0.4
AAR: the Kotlin and JNI sources are identical between that tag and this commit.

cohere-cache.patch is applied on top. It sizes the Cohere decoder's self KV cache to the
clip instead of always 1024 positions, which ONNX Runtime copies for every token.

TTS and speaker diarization are not built: Cookie never uses them.
Requires network access, ANDROID_HOME with the pinned NDK and CMake, and git.
"""
import hashlib
import os
import pathlib
import shutil
import subprocess
import urllib.request
import zipfile

COMMIT = '6c0b71b67a56dfde0ceb08e41789e66419818583'
REPOSITORY = 'https://github.com/k2-fsa/sherpa-onnx'
NDK = '28.0.13004108'
CMAKE = '3.31.6'  # kaldifst needs 3.24 or newer
ORT = '1.28.2'
ORT_URL = ('https://github.com/csukuangfj/onnxruntime-libs/releases/download/'
           'v%s/onnxruntime-android-%s.zip' % (ORT, ORT))
ORT_ZIP_SHA256 = '01518867f78241138b6aa25925802e843a4fa9085af8d303d49e35bbb52aff4d'
# Same bytes as the ONNX Runtime in the official AAR, so link and run time agree.
ORT_SO_SHA256 = '33847ad43bffe204699fd4a27f7f3603452a8cdaf2f9a44983a0bc31ffcf2da1'

ROOT = pathlib.Path(__file__).resolve().parents[2]
CACHE = ROOT / '.cache'
SOURCE = CACHE / 'sherpa-src'
BUILD = CACHE / 'sherpa-build-arm64'
RUNTIME = CACHE / ('onnxruntime-android-' + ORT)
PATCH = ROOT / 'tools/sherpa/cohere-cache.patch'
OUTPUT = CACHE / ('libsherpa-onnx-jni-%s-cookie1.so' % COMMIT[:9])


def fail(message):
    raise SystemExit('build-native.py: ' + message)


def run(*command, **kwargs):
    subprocess.run([str(c) for c in command], check=True, **kwargs)


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


sdk = pathlib.Path(os.environ.get('ANDROID_HOME') or fail('ANDROID_HOME is not set'))
ndk = sdk / 'ndk' / NDK
cmake = sdk / 'cmake' / CMAKE / 'bin'
for required in (ndk, cmake):
    if not required.is_dir():
        fail('missing %s' % required)

if not (SOURCE / '.git').is_dir():
    SOURCE.mkdir(parents=True, exist_ok=True)
    run('git', 'init', '-q', SOURCE)
    run('git', '-C', SOURCE, 'remote', 'add', 'origin', REPOSITORY)
run('git', '-C', SOURCE, 'fetch', '-q', '--depth', '1', 'origin', COMMIT)
run('git', '-C', SOURCE, 'checkout', '-q', '--force', COMMIT)
if subprocess.check_output(['git', '-C', str(SOURCE), 'status', '--porcelain']).strip():
    fail('%s has local changes; the build must match the pinned commit' % SOURCE)
run('git', '-C', SOURCE, 'apply', PATCH)

runtime_so = RUNTIME / 'jni/arm64-v8a/libonnxruntime.so'
archive = CACHE / ('onnxruntime-android-%s.zip' % ORT)
if not archive.is_file():
    partial = archive.with_suffix('.part')
    urllib.request.urlretrieve(ORT_URL, partial)
    partial.replace(archive)
if sha256(archive) != ORT_ZIP_SHA256:
    fail('%s does not match its pin; delete it and retry' % archive)
# Always extract again, so the headers compiled here are the pinned ones too.
shutil.rmtree(RUNTIME, ignore_errors=True)
with zipfile.ZipFile(archive) as z:
    z.extractall(RUNTIME)
if sha256(runtime_so) != ORT_SO_SHA256:
    fail('ONNX Runtime does not match the pinned bytes')

environment = dict(os.environ,
                   SHERPA_ONNXRUNTIME_LIB_DIR=str(runtime_so.parent),
                   SHERPA_ONNXRUNTIME_INCLUDE_DIR=str(RUNTIME / 'headers'))
for name in ('CPLUS_INCLUDE_PATH', 'C_INCLUDE_PATH', 'LIBRARY_PATH', 'CFLAGS', 'CXXFLAGS', 'LDFLAGS'):
    environment.pop(name, None)
prefix = '-ffile-prefix-map=%s=/cookie' % CACHE
shutil.rmtree(BUILD, ignore_errors=True)
run(cmake / 'cmake', '-S', SOURCE, '-B', BUILD, '-G', 'Ninja',
    '-DCMAKE_MAKE_PROGRAM=%s' % (cmake / 'ninja'),
    '-DCMAKE_TOOLCHAIN_FILE=%s' % (ndk / 'build/cmake/android.toolchain.cmake'),
    '-DANDROID_ABI=arm64-v8a', '-DANDROID_PLATFORM=android-21',
    '-DCMAKE_BUILD_TYPE=Release', '-DBUILD_SHARED_LIBS=ON',
    '-DCMAKE_C_FLAGS=' + prefix, '-DCMAKE_CXX_FLAGS=' + prefix,
    '-DSHERPA_ONNX_ENABLE_JNI=ON', '-DSHERPA_ONNX_ENABLE_TTS=OFF',
    '-DSHERPA_ONNX_ENABLE_SPEAKER_DIARIZATION=OFF', '-DSHERPA_ONNX_ENABLE_BINARY=OFF',
    '-DSHERPA_ONNX_ENABLE_C_API=OFF', '-DSHERPA_ONNX_ENABLE_PYTHON=OFF',
    '-DSHERPA_ONNX_ENABLE_TESTS=OFF', '-DSHERPA_ONNX_ENABLE_CHECK=OFF',
    '-DSHERPA_ONNX_ENABLE_PORTAUDIO=OFF', '-DSHERPA_ONNX_LINK_LIBSTDCPP_STATICALLY=OFF',
    env=environment)
run(cmake / 'cmake', '--build', BUILD, '--target', 'sherpa-onnx-jni', '-j', os.environ.get('JOBS', '6'),
    env=environment)
built = [p for p in BUILD.rglob('libsherpa-onnx-jni.so')]
if len(built) != 1:
    fail('expected one JNI library, found %d' % len(built))
strip = ndk / 'toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip'
run(strip, '--strip-unneeded', '-o', OUTPUT, built[0])
print('%s\n  bytes  %d\n  sha256 %s' % (OUTPUT, OUTPUT.stat().st_size, sha256(OUTPUT)))

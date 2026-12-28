#!/usr/bin/env python3
"""Verify the runtime, then stage only the Kotlin API and two ARM64 libraries.

Classes and ONNX Runtime come from the official v2.0.4 AAR. The JNI library is built by
build-native.py from a later pinned commit, because no release has Cohere Transcribe 2.0
support yet. Once one does, pin its AAR here and delete build-native.py.

Every integrity check is an explicit failure, never an `assert`, so `python3 -O`
cannot disable it. With `--offline` (passed by Gradle when the build runs offline)
a missing cache is a clear error instead of a silent network fetch, and a failed
download is always reported with the path a manual copy must land at.
"""
import hashlib
import pathlib
import sys
import urllib.error
import urllib.request
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / 'voiceinput-shared/build/sherpa'
CACHE = ROOT / '.cache/sherpa-onnx-2.0.4.aar'
URL = 'https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar'
ARCHIVE_SIZE = 58117176
ARCHIVE_SHA256 = '1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc'
PINS = {
    'classes.jar': '9a265f3a7f9e3c28aaa2f7922f4725d33b4b0b7e72f565851b841e0333dfd4b3',
    'jni/arm64-v8a/libonnxruntime.so': '33847ad43bffe204699fd4a27f7f3603452a8cdaf2f9a44983a0bc31ffcf2da1',
}
NATIVE = ROOT / '.cache/libsherpa-onnx-jni-6c0b71b67-cookie1.so'
NATIVE_NAME = 'jni/arm64-v8a/libsherpa-onnx-jni.so'
NATIVE_SHA256 = 'a1e960a49d1ee5653c4f83c2ab8dfca427293babcc9403dd1d7e3400a1e30c18'
OFFLINE = '--offline' in sys.argv[1:]


def fail(message):
    """SystemExit survives `python -O`; asserts do not."""
    raise SystemExit('prepare.py: ' + message)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def verify(label, actual, expected):
    if actual != expected:
        fail('%s sha256 mismatch: expected %s, got %s' % (label, expected, actual))


CACHE.parent.mkdir(exist_ok=True)
if not CACHE.exists():
    if OFFLINE:
        fail('offline build, but %s is missing; run once without --offline to fetch it'
             % CACHE)
    temporary = CACHE.with_suffix('.part')
    try:
        urllib.request.urlretrieve(URL, temporary)
    except (OSError, urllib.error.URLError) as error:
        try:
            temporary.unlink()
        except OSError:
            pass
        fail('could not download %s (%s); place the AAR manually at %s'
             % (URL, error, CACHE))
    temporary.replace(CACHE)

size = CACHE.stat().st_size
if size != ARCHIVE_SIZE:
    fail('archive size mismatch: expected %d, got %d' % (ARCHIVE_SIZE, size))
verify('archive', sha256(CACHE.read_bytes()), ARCHIVE_SHA256)

def stage(name, content, digest):
    verify(name, sha256(content), digest)
    dest = OUT / name
    dest.parent.mkdir(parents=True, exist_ok=True)
    if not dest.exists() or dest.read_bytes() != content:
        dest.write_bytes(content)
    # Verify what the build will actually load, not only its source.
    verify('extracted ' + name, sha256(dest.read_bytes()), digest)


if not NATIVE.is_file():
    fail('%s is missing; build it once with python3 tools/sherpa/build-native.py' % NATIVE)
stage(NATIVE_NAME, NATIVE.read_bytes(), NATIVE_SHA256)

with zipfile.ZipFile(CACHE) as archive:
    members = set(archive.namelist())
    for name, digest in PINS.items():
        if name not in members:
            fail('pinned member %s is missing from the archive' % name)
        stage(name, archive.read(name), digest)
print('Verified sherpa-onnx 2.0.4 classes and ONNX Runtime, and the JNI library built from 6c0b71b67 plus cohere-cache.patch')

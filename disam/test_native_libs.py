"""Packaging regression checks against the pinned local QPlay input."""
import hashlib
import os
from pathlib import Path
import struct
import unittest

from native_libs import ARM64_USB, native_input, validate_library

QPLAY = Path(os.environ.get('QPLAY_HOME', Path(__file__).resolve().parents[2] / 'QPlay'))
LIBS = QPLAY / 'source/app/src/main/jniLibs'


class NativeLibrariesTest(unittest.TestCase):
    def test_arm64_fix_preserves_code_and_is_idempotent(self):
        data = (LIBS / ARM64_USB.removeprefix('lib/')).read_bytes()
        with self.assertRaisesRegex(ValueError, 'invalid shdr'):
            validate_library(ARM64_USB, data)
        result = native_input(ARM64_USB, data)
        self.assertEqual('ad0d10c2c6cdccd7dce885c3f8f8cafcff4e7d35ca48be485a62dc7e2151c106',
                         hashlib.sha256(result).hexdigest())
        table, = struct.unpack_from('<Q', data, 40)
        self.assertEqual(data[:40], result[:40])
        self.assertEqual(data[48:table], result[48:table])
        self.assertEqual(native_input(ARM64_USB, result), result)

    def test_unknown_malformed_library_is_rejected(self):
        data = (LIBS / ARM64_USB.removeprefix('lib/')).read_bytes()
        with self.assertRaisesRegex(ValueError, 'invalid shdr'):
            native_input(ARM64_USB, data + b'\x00')

    def test_other_bundled_libraries_remain_unchanged(self):
        for name in ('arm64-v8a/libovmsink.so', 'arm64-v8a/libusb1.0.so',
                     'armeabi-v7a/libovmsink.so', 'armeabi-v7a/libusbio.so'):
            with self.subTest(name=name):
                data = (LIBS / name).read_bytes()
                self.assertEqual(native_input('lib/' + name, data), data)

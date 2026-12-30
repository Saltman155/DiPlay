"""Sign the DiSam release APK using the original ICCOA SDK DEX and verified native libraries."""
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile

from native_libs import native_input, validate_library

EXPECTED = '22db1a2fc8fb168938ad6ba10e5de99258f128664eeb47b675eac8b2148f7236'


def release_signer():
    location = os.environ.get('DISAM_SIGNING_DIR', '').strip()
    if not location:
        raise SystemExit('Set DISAM_SIGNING_DIR to the private DiSam signing directory.')
    folder = Path(location).expanduser().absolute()
    store = folder / 'disam.p12'
    password_file = folder / 'disam.pass'
    if not folder.is_dir() or not all(f.is_file() for f in (store, password_file)):
        raise SystemExit('DiSam release signing files are missing.')
    for item in (folder, store, password_file):
        if item.is_symlink() or (os.name == 'posix' and item.stat().st_mode & 0o077):
            raise SystemExit('Keep DiSam signing inputs private: directory 0700, files 0600.')
    # The PKCS12 key and keystore use the same password. Only its file path is passed to Java.
    return ['--ks', store, '--ks-type', 'PKCS12', '--ks-key-alias', 'disam',
            '--ks-pass', f'file:{password_file}']


def package(dex_path, android, build_tools, version):
    tools = Path(android) / 'build-tools' / build_tools
    sdk = Path(dex_path).read_bytes()
    if hashlib.sha256(sdk).hexdigest() != EXPECTED:
        raise SystemExit('ICCOA SDK mismatch. Review the new SDK, stubs and dependencies before upgrading.')
    signing_args = release_signer()
    sources = list(Path('build/outputs/apk/release').glob('*-unsigned.apk'))
    if len(sources) != 1:
        raise SystemExit('Expected one unsigned release APK from assembleRelease.')
    source = sources[0]
    output = Path('build/outputs/disam') / f'DiSam-{version}.apk'
    output.parent.mkdir(parents=True, exist_ok=True)
    signer = ['java', '-jar', tools / 'lib/apksigner.jar']
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        assembled, aligned, signed = (Path(tmp) / f'{p}.apk' for p in ('assembled', 'aligned', 'signed'))
        with zipfile.ZipFile(source) as src, zipfile.ZipFile(assembled, 'w') as dest:
            classes = []
            for item in src.infolist():
                name = item.filename
                if re.fullmatch(r'META-INF/(?:MANIFEST\.MF|[^/]+\.(?:RSA|DSA|SF|EC))', name, re.I):
                    continue
                match = re.fullmatch(r'classes(\d*)\.dex', name)
                if match:
                    classes.append(int(match[1] or '1'))
                data = src.read(item)
                if name.startswith('lib/') and name.endswith('.so'):
                    data = native_input(name, data)
                dest.writestr(item, data)
            if not classes or sorted(classes) != list(range(1, max(classes) + 1)):
                raise ValueError('Non-contiguous DEX files')
            extra = f'classes{max(classes)+1}.dex'
            dest.writestr(extra, sdk, compress_type=zipfile.ZIP_DEFLATED)
        subprocess.run([tools / 'zipalign', '-f', '4', assembled, aligned], check=True)
        subprocess.run([*signer, 'sign', *signing_args,
                        '--v4-signing-enabled', 'false', '--out', signed, aligned], check=True)
        subprocess.run([*signer, 'verify', '--verbose', signed], check=True)
        subprocess.run([tools / 'zipalign', '-c', '4', signed], check=True)
        with zipfile.ZipFile(signed) as apk:
            if apk.testzip() or apk.read(extra) != sdk:
                raise ValueError('Invalid SDK package')
            for name in apk.namelist():
                if name.startswith('lib/') and name.endswith('.so'):
                    validate_library(name, apk.read(name))
            for abi in ('arm64-v8a', 'armeabi-v7a'):
                for lib in ('libovmsink.so', 'libusbio.so'):
                    apk.getinfo(f'lib/{abi}/{lib}')
            apk.getinfo('assets/ccd.data')
            apk.getinfo('assets/byd-hud-icons/0x1.png')
        signed.replace(output)
    print(output, hashlib.sha256(output.read_bytes()).hexdigest())


if __name__ == '__main__':
    package(*sys.argv[1:])

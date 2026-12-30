"""Check ARM libraries before signing, including bionic's ELF table alignment rules."""

import hashlib
import struct

ARM64_USB = 'lib/arm64-v8a/libusbio.so'
QPLAY_USB_SHA256 = '74f97c4752032084f02a48ac036aee135e60722dc61262ab2d577e667ea527db'


def align_usb(data):
    """Correct only the known malformed QPlay 0.9.13 ELF64 metadata.

    The two non-loaded sections were moved when the upstream compatibility
    table was added. Their new file offsets landed in sh_addr instead of
    sh_offset. The following section header table was left 4 bytes off.
    """
    if hashlib.sha256(data).hexdigest() != QPLAY_USB_SHA256:
        return data
    elf = bytearray(data)
    table, = struct.unpack_from('<Q', elf, 40)
    for index in (22, 23):  # .comment and .shstrtab
        entry = table + index * 64
        location, = struct.unpack_from('<Q', elf, entry + 16)
        struct.pack_into('<QQ', elf, entry + 16, 0, location)
    padding = (-table) % 8
    elf[table:table] = bytes(padding)
    struct.pack_into('<Q', elf, 40, table + padding)
    return bytes(elf)


def validate_library(name, data):
    """Fail packaging on invalid offsets, before the SDK's onBind tries to load a library.

    See Android 10 bionic/linker/linker_phdr.cpp, ReadSectionHeaders and ReadDynamicSection.
    """
    arm64 = name.startswith('lib/arm64-v8a/')
    if not arm64 and not name.startswith('lib/armeabi-v7a/'):
        raise ValueError(f'{name}: unsupported ABI')
    if len(data) < 64 or data[:6] != (b'\x7fELF\x02\x01' if arm64 else b'\x7fELF\x01\x01'):
        raise ValueError(f'{name}: invalid ELF class or byte order')
    machine, = struct.unpack_from('<H', data, 18)
    if machine != (183 if arm64 else 40):
        raise ValueError(f'{name}: wrong ELF machine')
    word = 8 if arm64 else 4
    phoff, shoff = struct.unpack_from('<QQ' if arm64 else '<II', data, 32 if arm64 else 28)
    phsize, phnum, shsize, shnum, names = struct.unpack_from('<5H', data, 54 if arm64 else 42)

    def check(label, offset, size, alignment):
        if offset <= 0 or size <= 0 or offset + size > len(data) or offset % alignment:
            raise ValueError(f'{name}: invalid {label} offset/size {offset}/{size}, alignment {alignment}')

    if (phsize, shsize) != ((56, 64) if arm64 else (32, 40)) or not 0 < names < shnum:
        raise ValueError(f'{name}: invalid ELF header sizes or section table index')
    check('phdr', phoff, phnum * phsize, word)
    check('shdr', shoff, shnum * shsize, word)
    sections = [struct.unpack_from('<IIQQQQIIQQ' if arm64 else '<10I', data, shoff + i * shsize)
                for i in range(shnum)]
    dynamic = next((s for s in sections if s[1] == 6), None)
    if not dynamic or dynamic[6] >= shnum or sections[dynamic[6]][1] != 3:
        raise ValueError(f'{name}: missing dynamic section or linked strings')
    check('.dynamic', dynamic[4], dynamic[5], word)
    check('.dynstr', *sections[dynamic[6]][4:6], 1)
    check('.shstrtab', *sections[names][4:6], 1)
    for i in range(phnum):
        entry = struct.unpack_from('<II6Q' if arm64 else '<8I', data, phoff + i * phsize)
        if entry[0] == 2:  # PT_DYNAMIC
            if (entry[2 if arm64 else 1], entry[5 if arm64 else 4]) == dynamic[4:6]:
                return
    raise ValueError(f'{name}: PT_DYNAMIC does not match .dynamic')


def native_input(name, data):
    if name == ARM64_USB:
        data = align_usb(data)
    validate_library(name, data)
    return data

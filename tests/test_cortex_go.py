"""Exercise the actual Cortex ELF editor on fixtures. No guest code is executed."""
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
CPP = ROOT / 'vendor/cortex/app/src/main/cpp'
PATCH = ROOT / 'scripts/patches/cortex-go-stack.patch'
HEADER = struct.Struct('<II6Q')
TEXT = HEADER.pack(1, 5, 0, 0, 0, 4096, 4096, 4096)
DATA = HEADER.pack(1, 6, 4096, 0x12001000, 0, 256, 512, 4096)
NOTE = HEADER.pack(4, 4, 768, 768, 768, 16, 16, 4)
STACK = HEADER.pack(0x6474e551, 6, 0, 0, 0, 0, 0, 16)


def fixture(entries):
    # No space between the loads and more than 128 MiB between their addresses.
    image = bytearray(4352)
    struct.pack_into('<4sBB10xHH', image, 0, b'\x7fELF', 2, 1, 3, 183)
    struct.pack_into('<Q', image, 32, 64)
    struct.pack_into('<HH', image, 54, HEADER.size, len(entries))
    image[64:64 + HEADER.size * len(entries)] = b''.join(entries)
    struct.pack_into('<9I', image, 1024, 0xf94007e8, 0xf9400be0, 0xf9400fe1, 0xf94013e2,
                     0xf94017e3, 0xf9401be4, 0xf9401fe5, 0xd4000001, 0xb13ffc1f)
    return bytes(image)


class CortexGoTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temp.cleanup)
        cls.work = Path(temp.name)
        shutil.copytree(CPP / 'hook', cls.work / 'hook')
        for src in [CPP / 'cortex-hook.c', *CPP.glob('*.h')]:
            shutil.copy(src, cls.work)
        subprocess.run(['git', 'apply', '-p5', PATCH], cwd=cls.work, check=True)
        # Supply inert bytes instead of requiring an Android NDK to compile a handler.
        (cls.work / 'gosys').mkdir()
        (cls.work / 'gosys/gosys_blob.h').write_text("""
#define GOSYS_BLOB_SIZE 4096
#define GOSYS_THUNKS_OFF 1536
#define GOSYS_ENTRY_OFF 1600
#define GOSYS_NOERR_OFF 1664
static unsigned char gosys_blob[GOSYS_BLOB_SIZE];
""")
        (cls.work / 'test.c').write_text("""
#define CORTEX_HOST_TEST 1
#include "cortex-hook.c"
int main(void) {
    memcpy(gosys_blob + GOSYS_BLOB_SIZE - sizeof(struct gosys_trailer), "CXGOEND1", 8);
    strcpy(g_cortex_root, "/fixture");
    g_cortex_root_len = strlen(g_cortex_root);
    int fd = open("fixture", O_RDONLY);
    struct stat st;
    if (fd < 0 || fstat(fd, &st)) return 1;
    printf("%d", prepare_go_program(fd, "fixture", &st));
    return close(fd);
}
""")
        subprocess.run(['cc', '-std=gnu11', '-I', CPP, 'test.c', '-ldl', '-pthread', '-o', 'test'],
                       cwd=cls.work, check=True)

    def prepare(self, expected, undo=False, runner='/app/runner'):
        result = subprocess.check_output(['./test'], cwd=self.work, text=True,
                                         env=dict(os.environ, CORTEX_NO_GOSYS=str(int(undo)),
                                                  CORTEX_EXEC_RUNNER=runner))
        self.assertEqual(str(expected), result)
        return (self.work / 'fixture').read_bytes()

    def test_append_repeat_and_exact_reversal(self):
        for entries in ([TEXT, STACK, NOTE, DATA, NOTE], [TEXT, NOTE, DATA, STACK, NOTE]):
            with self.subTest(stack=entries.index(STACK)):
                original = fixture(entries)
                (self.work / 'fixture').write_bytes(original)
                patched = self.prepare(1)
                self.assertGreater(len(patched), len(original))
                headers = list(HEADER.iter_unpack(patched[64:64 + len(entries) * HEADER.size]))
                self.assertEqual([1, 4, 1, 1, 4], [h[0] for h in headers])
                self.assertEqual([NOTE, NOTE], [HEADER.pack(*h) for h in headers if h[0] == 4])
                self.assertGreater(headers[3][3], headers[2][3] + headers[2][6])
                self.assertEqual(patched, self.prepare(0))
                # Android changes the native library directory on app updates.
                moved = self.prepare(1, runner='/updated/runner')
                self.assertNotEqual(patched, moved)
                self.assertEqual(len(patched), len(moved))
                self.assertEqual(original, self.prepare(1, undo=True))

    def test_no_usable_stack_leaves_file_alone(self):
        nonempty = HEADER.pack(0x6474e551, 6, 0, 0, 0, 0, 64, 16)
        executable = HEADER.pack(0x6474e551, 7, 0, 0, 0, 0, 0, 16)
        for entries in ([TEXT, DATA], [TEXT, nonempty, DATA], [TEXT, STACK, DATA, STACK],
                        [TEXT, executable, DATA]):
            with self.subTest(entries=entries):
                original = fixture(entries)
                (self.work / 'fixture').write_bytes(original)
                self.assertEqual(original, self.prepare(0))

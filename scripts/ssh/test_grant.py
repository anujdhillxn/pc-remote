from pathlib import Path
import runpy
import stat
import subprocess
import tempfile
import unittest
from xml.etree import ElementTree

HERE = Path(__file__).resolve().parent
grant = runpy.run_path(str(HERE / "pc-remote-grant"))
update = grant["update"]


class GrantTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)
        self.file = self.directory / 'authorized_keys'
        self.file.touch()
        private = self.directory / 'test'
        subprocess.run(['ssh-keygen', '-q', '-t', 'rsa', '-b', '2048', '-N', '', '-f', private], check=True)
        self.pub = private.with_suffix('.pub').read_text().split()[1]

    def test_restricted_record_and_revoke(self):
        update(self.directory, ['igbot', self.pub, 'A'*43])
        text = self.file.read_text()
        self.assertEqual(stat.S_IMODE(self.file.stat().st_mode), 0o644)
        self.assertTrue(text.startswith('restrict,port-forwarding,permitopen="127.0.0.1:8771",command="/bin/false" ssh-rsa '))
        fingerprint = subprocess.check_output(['ssh-keygen', '-lf', self.file], text=True).split()[1]
        self.assertEqual(grant['fingerprint'](text), fingerprint)
        update(self.directory, ['air-mouse', self.pub, 'B'*43])
        self.assertNotIn(':igbot:', self.file.read_text())
        self.assertEqual(len(self.file.read_text().splitlines()), 1)
        update(self.directory, ['revoke', fingerprint])
        self.assertEqual(self.file.read_bytes(), b'')

    def test_no_arbitrary_keys_options_paths_or_grants(self):
        for args in [
            ['control', self.pub, 'A'*43], ['admin', self.pub, 'A'*43], ['air-mouse', self.pub+'\n', 'A'*43],
            ['air-mouse', 'A'*372, 'A'*43], ['igbot', self.pub, 'A'*42+'\n'],
            ['revoke', '../foo'], ['igbot', self.pub, 'A'*43, '/tmp/foo'],
        ]:
            with self.assertRaises(ValueError):
                update(self.directory, args)
            self.assertEqual(self.file.read_bytes(), b'')

    def test_non_cached_polkit_action(self):
        action = ElementTree.parse(HERE / 'com.pcremote.pair-device.policy').find('action')
        self.assertEqual(action.findtext('annotate'), '/usr/local/libexec/pc-remote-grant')
        self.assertEqual(action.findtext('defaults/allow_active'), 'auth_admin')
        for who in ('allow_inactive', 'allow_any'):
            self.assertEqual(action.findtext('defaults/' + who), 'no')


if __name__ == '__main__':
    unittest.main()

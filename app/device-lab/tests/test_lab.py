import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

spec = importlib.util.spec_from_file_location('lab', Path(__file__).parents[1] / 'lab.py')
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

class LabTest(unittest.TestCase):
    def setUp(self):
        self.calls = []
        self.focus = m.QA
        self.change = False
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.base = Path(self.tmp.name)
        self.patch = patch.object(m, 'BASE', self.base)
        self.patch.start()
        self.addCleanup(self.patch.stop)
        self.lab = m.Lab({'serial': '192.0.2.1:12345'}, self.fake)

    def fake(self, argv, timeout=30):
        self.calls.append(argv)
        self.assertEqual(argv[1:3], ['-s', '192.0.2.1:12345'])
        a = argv[3:]
        if a == ['get-state']: return b'device'
        if a == ['shell', 'dumpsys', 'window']:
            return (
                '  Display: mDisplayId=8\n  mCurrentFocus=null\n'
                '  Display: mDisplayId=0 (organized)\n'
                f'  mCurrentFocus=Window{{abc u0 {self.focus}/.MainActivity}}\n'
                '  mTopFocusedDisplayId=0\n'
            ).encode()
        if a == ['shell','wm','size']: return b'Physical size: 1080x2412'
        if a == ['exec-out','screencap','-p']:
            if self.change: self.focus = 'com.android.vending'
            return b'\x89PNG\r\n\x1a\nmock'
        if a[:2] == ['exec-out','cat']: return b'<hierarchy/>'
        if a[:2] == ['shell','pidof']: return b'123'
        if a[0] == 'logcat': return b'Bearer secret https://example.test/private test@example.test'
        if a[:3] == ['exec-out','content','read']:
            b = io.BytesIO()
            with zipfile.ZipFile(b, 'w') as z: z.writestr('manifest.json', json.dumps({'applicationId':m.QA}))
            return b.getvalue()
        return b''

    def test_serial_must_be_explicit_and_not_shell_text(self):
        for serial in ['', 'x;reboot', 'x\nreboot', 'x $(whoami)']:
            with self.assertRaises(m.LabError): m.Lab({'serial':serial})

    def test_stable_and_other_apps_cannot_be_scope(self):
        for scope in ['all', 'com.neru.powlautotest', 'com.android.vending']:
            with self.assertRaises(m.LabError): m.Lab({'serial':'test', 'scope':scope})

    def test_ambiguous_or_secondary_display_blocks_input(self):
        for secondary, top in [('Window{def u0 other/.Activity}', '0'), ('null', '8')]:
            def window(argv, timeout=30):
                return self.fake(argv, timeout).replace(
                    b'mCurrentFocus=null', f'mCurrentFocus={secondary}'.encode()
                ).replace(b'mTopFocusedDisplayId=0', f'mTopFocusedDisplayId={top}'.encode())

            self.lab.execute = window
            with self.assertRaises(m.LabError):
                self.lab.tap(10, 10)
        self.assertFalse(any('input' in a for a in self.calls))

    def test_other_foreground_blocks_input(self):
        for package in ['com.android.vending','com.neru.powlautotest','com.android.settings','jp.co.incrementp.milemobile']:
            self.focus = package
            with self.assertRaises(m.LabError): self.lab.tap(10,10)
        self.assertFalse(any('input' in a for a in self.calls))

    def test_torima_is_opt_in(self):
        self.focus=m.TORIMA
        self.lab.allowed.add(m.TORIMA)
        self.lab.tap(100,100)
        self.assertEqual(self.calls[-1][-4:], ['input','tap','100','100'])

    def test_foreground_change_discards_capture(self):
        self.change = True
        with self.assertRaises(m.LabError): self.lab.snapshot(self.base/'out')
        self.assertFalse((self.base/'out'/'screen.png').exists())

    def test_failed_dump_is_not_reported_as_a_successful_capture(self):
        original=self.lab.execute
        def invalid(argv,timeout=30):
            if argv[3:5]==['exec-out','cat']:return b'ERROR: no hierarchy'
            return original(argv,timeout)
        self.lab.execute=invalid
        with self.assertRaises(m.LabError):self.lab.snapshot(self.base/'out')
        self.assertFalse((self.base/'out'/'screen.png').exists())

    def test_outside_bounds_is_not_tapped(self):
        for x,y in [(-1,0),(1080,0),(0,2412)]:
            with self.assertRaises(m.LabError): self.lab.tap(x,y)
        self.assertFalse(any('input' in a for a in self.calls))

    def test_stop_and_budget_block_input(self):
        (self.base/'STOP').touch()
        with self.assertRaises(m.LabError): self.lab.tap(10,10)
        (self.base/'STOP').unlink()
        self.lab.actions=self.lab.max_actions
        with self.assertRaises(m.LabError): self.lab.tap(10,10)
        self.lab.actions=0
        self.lab.started-=181
        with self.assertRaises(m.LabError): self.lab.tap(10,10)

    def test_scenario_prevalidates_all_steps(self):
        with self.assertRaises(m.LabError):
            self.lab.scenario([{'action':'launch'},{'action':'shell','cmd':'reboot'}], self.base/'out')
        self.assertEqual(self.calls, [])

    def test_scenario_failure_stops_only_qa(self):
        self.focus='com.android.vending'
        with self.assertRaises(m.LabError): self.lab.scenario([{'action':'capture'}],self.base/'out')
        self.assertEqual(self.calls[-1][3:], ['shell','am','force-stop',m.QA])

    def test_evidence_has_qa_logs_and_diagnostics(self):
        self.lab.snapshot(self.base/'out')
        self.lab.diagnostics(self.base/'out')
        self.assertTrue((self.base/'out'/'diagnostics.zip').exists())
        log=(self.base/'out'/'qa-logcat.txt').read_text()
        self.assertNotIn('secret',log)
        self.assertNotIn('example.test',log)
        self.assertTrue(all('run-as' not in c and 'uninstall' not in c for c in self.calls))

class LocalInstallTest(unittest.TestCase):
    def test_wrong_id_and_signer_never_install(self):
        for wrong_id in (True, False):
            with tempfile.TemporaryDirectory() as t:
                root=Path(t);apk=root/'candidate.apk';apk.write_bytes(b'x'*1024)
                tools=root/'tools';(tools/'lib').mkdir(parents=True)
                (tools/('aapt.exe' if m.os.name=='nt' else 'aapt')).touch()
                (tools/'lib'/'apksigner.jar').touch()
                calls=[]
                def fake(argv,timeout=30):
                    calls.append(argv)
                    if 'badging' in argv:
                        pkg='com.neru.powlautotest' if wrong_id else m.QA
                        return ("package: name='"+pkg+"' versionCode='100099'").encode()
                    if '--print-certs' in argv:
                        char='a' if str(apk) in argv else 'b'
                        return ('Signer #1 certificate SHA-256 digest: '+char*64).encode()
                    if 'get-state' in argv:return b'device'
                    if 'path' in argv:return b'package:/data/app/qa-test/base.apk'
                    if 'pull' in argv:Path(argv[-1]).write_bytes(b'old')
                    return b''
                lab=m.Lab({'serial':'test'},fake)
                with self.assertRaises(m.LabError):lab.install_local(apk,tools,root/'out')
                self.assertFalse(any('install' in c for c in calls))

    def test_public_channel_rejects_stable_manifest(self):
        with patch.object(m.urllib.request, 'urlopen', return_value=io.BytesIO(json.dumps({'applicationId':'com.neru.powlautotest'}).encode())):
            lab=m.Lab({'serial':'test'},lambda argv,timeout=30:b'device')
            with self.assertRaises(m.LabError):lab.install_channel(Path('unused'))

if __name__=='__main__': unittest.main()

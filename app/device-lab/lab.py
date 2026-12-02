"""Local, bounded ADB runner. Python 3.10+, no third-party modules or server."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time
import urllib.request
import zipfile
import xml.etree.ElementTree as ET

QA = 'com.neru.powlautotest.qa'
TORIMA = 'jp.co.incrementp.milemobile'
BASE = Path(__file__).resolve().parent
MANIFEST = 'https://github.com/Wacky1425/torima-auto/releases/download/qa-channel-torima/manifest.json'

class LabError(RuntimeError):
    pass

def run(argv, timeout=30):
    r = subprocess.run([str(x) for x in argv], capture_output=True, timeout=timeout)
    if r.returncode:
        # Do not echo arbitrary device output or authentication details.
        raise LabError('Command failed: ' + str(argv[0]))
    return r.stdout

class Lab:
    def __init__(self, config, executor=run):
        self.config = config
        self.execute = executor
        self.serial = config.get('serial', '')
        if not re.fullmatch(r'[a-zA-Z0-9_.:\[\]-]{1,180}', self.serial):
            raise LabError('Set one explicit serial in local.json')
        if config.get('scope', 'qa') not in ('qa', 'qa-torima'):
            raise LabError('Unsupported scope')
        self.allowed = {QA} | ({TORIMA} if config.get('scope') == 'qa-torima' else set())
        self.started = time.monotonic()
        self.actions = 0
        self.max_seconds = min(180, max(1, int(config.get('max_seconds', 120))))
        self.max_actions = min(60, max(1, int(config.get('max_actions', 30))))
        self.adb = shutil.which('adb') or 'adb'

    def adb_run(self, *args, timeout=30):
        return self.execute([self.adb, '-s', self.serial, *args], timeout=timeout)

    def budget(self):
        if (BASE / 'STOP').exists():
            raise LabError('STOP file detected')
        if time.monotonic() - self.started >= self.max_seconds:
            raise LabError('Session time limit reached')
        if self.actions >= self.max_actions:
            raise LabError('Session action limit reached')

    def connected(self):
        if self.adb_run('get-state').strip() != b'device':
            raise LabError('Device offline or unauthorized; unlock/authorize it manually')

    def foreground(self):
        text = self.adb_run('shell', 'dumpsys', 'window').decode('utf-8', 'replace')
        displays = re.findall(r'^\s*mTopFocusedDisplayId=(\d+)\s*$', text, re.MULTILINE)
        focused = re.findall(r'^\s*mCurrentFocus=(.+)$', text, re.MULTILINE)
        focused = [line for line in focused if line.strip() != 'null']
        if displays != ['0'] or len(focused) != 1:
            raise LabError('Cannot establish a unique focused app')
        m = re.search(r'\s([A-Za-z0-9_.]+)/[A-Za-z0-9_.$]+', focused[0])
        if not m or m[1] not in self.allowed:
            raise LabError('Unexpected foreground; no input or capture permitted')
        return m[1]

    def guard(self):
        self.budget()
        self.connected()
        return self.foreground()

    def launch(self):
        self.budget()
        self.connected()
        self.adb_run('shell', 'am', 'start', '-W', '-n', QA + '/com.neru.powlautotest.MainActivity')
        self.actions += 1
        time.sleep(1)
        self.guard()

    def stop(self):
        # Available even after timeout/unexpected foreground. Never stops Torima/stable.
        self.adb_run('shell', 'am', 'force-stop', QA)

    def snapshot(self, folder):
        before = self.guard()
        screen = self.adb_run('exec-out', 'screencap', '-p')
        if not screen.startswith(b'\x89PNG\r\n\x1a\n'):
            raise LabError('Invalid screenshot')
        if self.guard() != before:
            raise LabError('Foreground changed during capture; discarded')
        # Device temporary path is fixed, never interpolated user shell text.
        self.adb_run('shell', 'rm', '-f', '/data/local/tmp/torima-lab.xml')
        self.adb_run('shell', 'uiautomator', 'dump', '/data/local/tmp/torima-lab.xml', timeout=15)
        xml = self.adb_run('exec-out', 'cat', '/data/local/tmp/torima-lab.xml')
        if self.guard() != before:
            raise LabError('Foreground changed during hierarchy capture; discarded')
        try:
            if ET.fromstring(xml).tag != 'hierarchy':
                raise LabError('Invalid UI hierarchy')
        except ET.ParseError:
            raise LabError('Missing UI hierarchy; no stale dump accepted')
        folder.mkdir(parents=True, exist_ok=True)
        (folder / 'screen.png').write_bytes(screen)
        (folder / 'ui.xml').write_bytes(xml)
        # No global logcat dump: only the QA process, with common secrets redacted.
        pid = self.adb_run('shell', 'pidof', QA).decode().strip()
        if re.fullmatch(r'[0-9]+', pid):
            logs = self.adb_run('logcat', '-d', '--pid=' + pid, '-t', '200').decode('utf-8', 'replace')
            logs = re.sub(r'https?://\S+|[\w.+-]+@[\w.-]+|(?i:bearer)\s+\S+', '[redacted]', logs)
            (folder / 'qa-logcat.txt').write_text(logs, encoding='utf-8')
        (folder / 'state.json').write_text(json.dumps({'foreground': before, 'capturedAt': int(time.time()*1000)}))

    def tap(self, x, y):
        self.guard()
        size = self.adb_run('shell', 'wm', 'size').decode()
        sizes = re.findall(r'(\d+)x(\d+)', size)
        if not sizes:
            raise LabError('Cannot establish screen bounds')
        w, h = map(int, sizes[-1])
        if not 0 <= x < w or not 0 <= y < h:
            raise LabError('Tap outside display')
        self.guard()
        self.adb_run('shell', 'input', 'tap', str(x), str(y))
        self.actions += 1

    def diagnostics(self, folder):
        self.guard()
        data = self.adb_run('exec-out', 'content', 'read', '--uri', 'content://' + QA + '.device-lab/diagnostics', timeout=30)
        import io
        try:
            with zipfile.ZipFile(io.BytesIO(data)) as z:
                m = json.loads(z.read('manifest.json'))
                if m.get('applicationId') != QA:
                    raise LabError('Wrong diagnostic app')
        except (ValueError, KeyError, zipfile.BadZipFile):
            raise LabError('QA diagnostic endpoint unavailable; requires device-lab QA build')
        folder.mkdir(parents=True, exist_ok=True)
        (folder / 'diagnostics.zip').write_bytes(data)

    def install_channel(self, folder):
        self.budget()
        self.connected()
        with urllib.request.urlopen(MANIFEST + '?t=' + str(time.time_ns()), timeout=30) as r:
            m = json.load(r)
        if (m.get('applicationId') != QA or m.get('channel') != 'qa' or m.get('appKey') != 'torima'
                or not re.fullmatch(r'https://github.com/Wacky1425/torima-auto/releases/download/qa-torima-[0-9]+/torima-qa-[0-9]+\.apk', m.get('apkUrl', ''))):
            raise LabError('Refuse non-QA distribution')
        if not 1024 <= m.get('sizeBytes', 0) <= 150*1024*1024:
            raise LabError('Invalid distribution size')
        with urllib.request.urlopen(m['apkUrl'], timeout=30) as r:
            data = r.read(m['sizeBytes'] + 1)
        if len(data) != m['sizeBytes'] or hashlib.sha256(data).hexdigest() != m['sha256']:
            raise LabError('APK hash mismatch')
        folder.mkdir(parents=True, exist_ok=True)
        apk = folder / 'torima-qa.apk'
        apk.write_bytes(data)
        # No uninstall, downgrade, -g, or signature bypass. Android verifies signer.
        output = self.adb_run('install', '-r', str(apk.resolve()), timeout=90)
        if b'Success' not in output:
            raise LabError('Android refused QA update; do not uninstall')
        (folder / 'installed-manifest.json').write_text(json.dumps(m, ensure_ascii=False), encoding='utf-8')
        self.actions += 1


    def install_local(self, apk, build_tools, folder):
        self.budget()
        self.connected()
        apk = apk.resolve()
        if not apk.is_file() or not 1024 <= apk.stat().st_size <= 150*1024*1024:
            raise LabError('Invalid local APK')
        aapt = build_tools / ('aapt.exe' if os.name == 'nt' else 'aapt')
        signer = build_tools / 'lib' / 'apksigner.jar'
        if not aapt.is_file() or not signer.is_file():
            raise LabError('Android build-tools with aapt and lib/apksigner.jar required')
        badging = self.execute([str(aapt), 'dump', 'badging', str(apk)]).decode()
        found = re.search(r"package: name='([^']+)' versionCode='([0-9]+)'", badging)
        if not found or found[1] != QA or int(found[2]) < 100001:
            raise LabError('Refuse a local APK other than Torima QA')
        def certificate(path):
            out = self.execute(['java', '-jar', str(signer), 'verify', '--print-certs', str(path)]).decode()
            match = re.findall(r'Signer #1 certificate SHA-256 digest: ([a-fA-F0-9]{64})', out)
            if len(match) != 1:
                raise LabError('Cannot verify APK signer')
            return match[0].lower()
        candidate = certificate(apk)
        installed = self.adb_run('shell', 'pm', 'path', QA).decode().splitlines()
        bases = [line[8:] for line in installed if line.startswith('package:') and line.endswith('/base.apk')]
        if len(bases) != 1 or not re.fullmatch(r'/data/app/[a-zA-Z0-9_/+=.~-]+/base.apk', bases[0]):
            raise LabError('Install the verified public QA first to establish the signer')
        folder.mkdir(parents=True, exist_ok=True)
        previous = folder / 'previous-qa.apk'
        self.adb_run('pull', bases[0], str(previous.resolve()))
        if candidate != certificate(previous):
            raise LabError('Local APK signer differs from installed QA; do not uninstall')
        out = self.adb_run('install', '-r', str(apk), timeout=90)
        if b'Success' not in out:
            raise LabError('Android refused local QA update; no downgrade/uninstall attempted')
        self.actions += 1
        (folder / 'local-install.json').write_text(json.dumps({'versionCode':int(found[2]),
            'sha256':hashlib.sha256(apk.read_bytes()).hexdigest(), 'signerVerifiedAgainstInstalledQa':True}))


    def scenario(self, steps, folder):
        if not isinstance(steps, list) or not 1 <= len(steps) <= self.max_actions:
            raise LabError('Invalid scenario length')
        # Validate the whole plan before the first device mutation.
        for step in steps:
            if not isinstance(step, dict) or step.get('action') not in ('launch', 'capture', 'tap', 'wait', 'diagnostics'):
                raise LabError('Unsupported scenario step')
            if step['action'] == 'tap' and (type(step.get('x')) is not int or type(step.get('y')) is not int):
                raise LabError('Invalid tap coordinates')
            if step['action'] == 'wait' and (type(step.get('seconds')) not in (int, float) or not 0 <= step['seconds'] <= 10):
                raise LabError('Invalid wait')
        try:
            for i, step in enumerate(steps):
                self.budget()
                action = step['action']
                if action == 'launch':
                    self.launch()
                elif action == 'capture':
                    self.snapshot(folder / str(i))
                elif action == 'tap':
                    self.tap(step['x'], step['y'])
                elif action == 'diagnostics':
                    self.diagnostics(folder)
                else:
                    until = time.monotonic() + step['seconds']
                    while time.monotonic() < until:
                        self.guard()
                        time.sleep(min(.25, max(0, until - time.monotonic())))
        finally:
            self.stop()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--config', type=Path, default=BASE / 'local.json')
    p.add_argument('command', choices=['doctor', 'update', 'smoke', 'observe', 'capture', 'diagnostics', 'tap', 'stop', 'scenario', 'install-local'])
    p.add_argument('--seconds', type=int, default=30)
    p.add_argument('--apk', type=Path)
    p.add_argument('--build-tools', type=Path)
    p.add_argument('--plan', type=Path)
    p.add_argument('--x', type=int)
    p.add_argument('--y', type=int)
    a = p.parse_args()
    config = json.loads(a.config.read_text(encoding='utf-8-sig'))
    lab = Lab(config)
    folder = BASE / 'artifacts' / (time.strftime('%Y%m%d-%H%M%S') + '-' + str(os.getpid()))
    # Emergency stop must work while another session holds the runner lock.
    if a.command == 'stop':
        (BASE / 'STOP').touch()
        lab.stop()
        print('QA stopped; remove STOP only after reviewing the reason')
        return
    lock = BASE / '.device-lock'
    fd = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY)
    os.close(fd)
    try:
        if a.command == 'doctor':
            lab.connected()
            print(json.dumps({'adb': True, 'serialSelected': True, 'scope': config.get('scope', 'qa'),
                              'python': sys.version.split()[0], 'git': bool(shutil.which('git')),
                              'java': bool(shutil.which('java')), 'codex': bool(shutil.which('codex') or shutil.which('codex.cmd'))}))
        elif a.command == 'stop':
            lab.stop()
        elif a.command == 'update':
            lab.install_channel(folder)
        elif a.command == 'install-local':
            if a.apk is None or a.build_tools is None:
                raise LabError('install-local requires --apk and --build-tools')
            lab.install_local(a.apk, a.build_tools, folder)
        elif a.command == 'scenario':
            if a.plan is None:
                raise LabError('scenario requires --plan')
            lab.scenario(json.loads(a.plan.read_text(encoding='utf-8-sig')), folder)
        elif a.command == 'tap':
            if a.x is None or a.y is None:
                raise LabError('tap requires --x and --y')
            lab.tap(a.x, a.y)
        elif a.command in ('smoke', 'observe'):
            if not 1 <= a.seconds <= min(120, lab.max_seconds - 15):
                raise LabError('Use 1..min(120, max_seconds-15) observation seconds')
            if a.command == 'smoke':
                lab.launch()
            until = time.monotonic() + a.seconds
            i = 0
            try:
                while time.monotonic() < until:
                    lab.snapshot(folder / str(i))
                    i += 1
                    time.sleep(2)
                lab.diagnostics(folder)
            finally:
                lab.stop()
        elif a.command == 'capture':
            lab.snapshot(folder)
        elif a.command == 'diagnostics':
            lab.diagnostics(folder)
        print('Finished: ' + str(folder))
    except BaseException:
        if a.command != 'doctor':
            try:
                lab.stop()
            except Exception:
                pass
        raise
    finally:
        lock.unlink(missing_ok=True)

if __name__ == '__main__':
    try:
        main()
    except (LabError, OSError, ValueError, subprocess.SubprocessError) as e:
        print('Stopped: ' + str(e), file=sys.stderr)
        sys.exit(1)

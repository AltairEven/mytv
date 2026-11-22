#!/usr/bin/env python3
"""Run the native PIN/schedule screens on the workspace's local TV emulator only."""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
WORKSPACE = ROOT.parent
STATE = WORKSPACE / '.android' / 'preview-user'
SDK = WORKSPACE / '.android' / 'preview-sdk'
AVD_HOME = WORKSPACE / '.android' / 'preview-avd'
SERIAL = 'emulator-5560'
PACKAGE = 'com.gathin.tvhome.preview'
AVD = 'GlassTV_UI_API34'
# Public demonstration credential, unrelated to the television's private project PIN.
DEMO_PIN = '000000'


def environment():
    return dict(os.environ, ANDROID_HOME=str(SDK), ANDROID_SDK_ROOT=str(SDK),
                ANDROID_USER_HOME=str(STATE), ANDROID_EMULATOR_HOME=str(STATE),
                ANDROID_AVD_HOME=str(AVD_HOME), ANDROID_ADB_SERVER_PORT='5038',
                ADB_SERVER_SOCKET='tcp:5038')


def adb(*args, check=True, binary=False):
    result = subprocess.run(['/opt/homebrew/bin/adb', '-s', SERIAL, *args], env=environment(),
                            capture_output=True, text=not binary, timeout=30)
    if check and result.returncode:
        raise RuntimeError(result.stderr if not binary else 'Emulator ADB operation failed')
    return result.stdout if binary else result.stdout.strip()


def verify_emulator():
    if adb('shell', 'getprop', 'ro.kernel.qemu') != '1':
        raise RuntimeError('Refusing to operate: target is not a local emulator')


def launch():
    STATE.mkdir(parents=True, exist_ok=True)
    if not (SDK / 'emulator/emulator').is_file() or not (AVD_HOME / (AVD + '.ini')).is_file():
        raise RuntimeError('Local emulator is not configured; see docs/LOCAL_PREVIEW.md')
    adb('start-server')
    visible = any(line.split()[:1] == [SERIAL] for line in adb('devices', check=False).splitlines())
    if not visible:
        log = open(STATE / 'emulator.log', 'ab', buffering=0)
        subprocess.Popen([str(SDK / 'emulator/emulator'), '-avd', AVD, '-port', '5560',
                          '-no-snapshot', '-no-audio', '-no-boot-anim', '-gpu', 'auto'],
                         env=environment(), stdout=log, stderr=log, start_new_session=True)
        log.close()
    deadline = time.monotonic() + 180
    while time.monotonic() < deadline:
        if adb('get-state', check=False) == 'device' and adb('shell', 'getprop', 'sys.boot_completed') == '1':
            verify_emulator()
            adb('shell', 'wm', 'size', '1920x1080')
            adb('shell', 'wm', 'density', '240')
            return
        time.sleep(2)
    raise RuntimeError('Emulator not ready: unlock the Mac and allow the emulator ADB prompt; inspect .android/preview-user/emulator.log')


def refresh():
    verify_emulator()
    adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    build_env = dict(os.environ)
    build_env.setdefault('JAVA_HOME', '/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home')
    build_env.setdefault('ANDROID_HOME', '/opt/homebrew/share/android-commandlinetools')
    build_env.setdefault('GRADLE_USER_HOME', str(WORKSPACE / '.gradle'))
    build_env['ANDROID_USER_HOME'] = str(WORKSPACE / '.android')
    subprocess.run(['./gradlew', 'assembleDebug', '--console=plain', '-Dorg.gradle.vfs.watch=false'],
                   cwd=ROOT / 'launcher', env=build_env, check=True)
    apk = ROOT / 'launcher/app/build/outputs/apk/debug/app-debug.apk'
    adb('install', '-r', str(apk))
    status = adb('shell', 'content', 'call', '--uri', 'content://' + PACKAGE + '.viewing', '--method', 'status')
    if not status.startswith('Result: Bundle['):
        raise RuntimeError('Preview provider did not respond')
    # Reinstall preserves demo configuration. Never reads or replaces the real project credential.
    salt = bytes.fromhex('a4e1433ea72f410bf403274b2120414b')
    digest = hashlib.pbkdf2_hmac('sha256', DEMO_PIN.encode(), salt, 120000).hex()
    payload = base64.b64encode(json.dumps({'salt': salt.hex(), 'digest': digest}).encode()).decode()
    result = adb('shell', 'content', 'call', '--uri', 'content://' + PACKAGE + '.viewing',
                 '--method', 'provision', '--arg', payload)
    if not result.startswith('Result: Bundle['):
        raise RuntimeError('Could not provision the emulator demo verifier')
    adb('shell', 'am', 'start', '-a', 'android.intent.action.MAIN', '-n', PACKAGE + '/com.gathin.tvhome.ViewingSettingsActivity')
    print('Native preview ready. Demonstration PIN: 000000 (emulator only).')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['start', 'refresh', 'status', 'key', 'screenshot', 'stop'], nargs='?', default='start')
    parser.add_argument('value', nargs='?')
    args = parser.parse_args()
    if args.command == 'start':
        launch()
        refresh()
        return
    if args.command == 'refresh':
        refresh()
        return
    verify_emulator()
    if args.command == 'status':
        print(adb('shell', 'dumpsys', 'activity', 'activities'))
    elif args.command == 'key':
        if args.value not in ('UP', 'DOWN', 'LEFT', 'RIGHT', 'CENTER', 'BACK', 'ENTER', 'DEL'):
            parser.error('Choose UP/DOWN/LEFT/RIGHT/CENTER/BACK/ENTER/DEL')
        key = 'DPAD_' + args.value if args.value in ('UP', 'DOWN', 'LEFT', 'RIGHT', 'CENTER') else args.value
        adb('shell', 'input', 'keyevent', 'KEYCODE_' + key)
    elif args.command == 'screenshot':
        if not args.value:
            parser.error('Provide a local output PNG path')
        path = Path(args.value)
        data = adb('exec-out', 'screencap', '-p', binary=True)
        if not data.startswith(b'\x89PNG\r\n\x1a\n'):
            raise RuntimeError('Invalid screenshot')
        path.write_bytes(data)
    elif args.command == 'stop':
        adb('emu', 'kill')


if __name__ == '__main__':
    main()

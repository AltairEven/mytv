#!/usr/bin/env python3
"""Back up, update and verify the household TV; use the existing project ADB/TCL tools."""
import argparse
from datetime import datetime, timezone, timedelta
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import socket
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
UPSTREAM = ROOT / 'upstream'
# Local like tv-device.json, outside the repository: a Python with upstream's tools/requirements.txt,
# and the one scratch directory for reports, device backups and the patch checkout.
PYTHON = ROOT.parent / '.venv/bin/python'
WORK = ROOT.parent / 'work'
PACKAGE = 'com.gathin.tvhome'
THEME_FILE = '/sdcard/Android/data/' + PACKAGE + '/files/config.json'
LIBRARY_FLAGS = {'app_library': True, 'app_library_selection': True}
STATUS = 'content call --uri content://com.gathin.tvhome.viewing --method status'
ANDROID = '{http://schemas.android.com/apk/res/android}'


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def save(path, value):
    with open(path, 'x', opener=lambda name, flags: os.open(name, flags, 0o600)) as stream:
        json.dump(value, stream, ensure_ascii=False, indent=2)
        stream.write('\n')


def sha256(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


class ProjectTV:
    def __init__(self, host, port):
        self.env = dict(os.environ, TV_HOST=host, TV_PORT=str(port))

    def run(self, *args):
        for path, fix in ((UPSTREAM / 'tools/tv.py', 'git submodule update --init'),
                          (PYTHON, 'python3 -m venv ../.venv && ../.venv/bin/pip install -r upstream/tools/requirements.txt')):
            require(path.exists(), '本机环境未就绪，缺少 ' + str(path) + '；请在仓库根目录运行：' + fix)
        try:
            result = subprocess.run([str(PYTHON), '-I',
                str(UPSTREAM / 'tools/tv.py'), *args], env=self.env, cwd=UPSTREAM,
                text=True, capture_output=True, timeout=30)
        except (OSError, subprocess.TimeoutExpired) as error:
            raise RuntimeError('ADB 连接/命令失败；请核对指定 IP、调试开关和授权，不会扫描或循环重连。') from error
        require(result.returncode == 0, 'ADB 命令失败；请核对 IP、调试开关和授权。')
        return result.stdout.strip()

    def __call__(self, command):
        result = self.run(command)
        require(not re.search(r'(?im)^(?:error:|exception|permission denial|/system/bin/sh:)', result),
                '电视拒绝命令，已停止；没有自动修复配置。')
        return result

    def pull(self, remote, local):
        self.run('--pull', remote, str(local))
        os.chmod(local, 0o600)


def load_profile(path):
    profile = json.loads(path.read_text())
    for key in ('identity', 'stock_home', 'required_packages', 'expected_disabled', 'theme'):
        require(key in profile, '本地设备配置缺少字段：' + key)
    identity = profile['identity']
    # Each key reaches the TV shell as `getprop <key>`, so only property-name characters pass.
    require(isinstance(identity, dict) and identity and all(
        re.fullmatch(r'[\w.-]+', key) and isinstance(value, str) for key, value in identity.items()),
        '设备身份应为非空的 getprop 属性 → 期望值')
    require(re.fullmatch(r'[\w.]+/[\w.]+', profile['stock_home']), '无效的原 HOME 组件')
    require(isinstance(profile['theme'], dict), '本地设备的主题预期值必须是 JSON 对象')
    return profile


def field(text, key):
    match = re.search(r'\b' + re.escape(key) + r'=([^,}\]\s]+)', text)
    require(match is not None, '状态缺少字段：' + key)
    return match.group(1)


def provider_result(text):
    """content call prints 'Result: Bundle[...]' only on success; a rejected call prints the exception."""
    if text.startswith('Result: Bundle['):
        return text
    reason = re.search(r'\w+Exception: ([^\n]+)', text)
    raise RuntimeError('电视未接受请求' + ('：' + reason.group(1) if reason else ''))


def policy(text):
    provider_result(text)
    try:
        value = json.JSONDecoder().raw_decode(text.split('policy_json=', 1)[1])[0]
    except (ValueError, IndexError) as error:
        raise RuntimeError('无法解析时段规则') from error
    require(isinstance(value, dict) and type(value.get('enabled')) is bool
            and len(value.get('days', [])) == 7, '时段规则结构不完整')
    return value


def services(text):
    result = set()
    for component in text.split(':'):
        if component in ('', 'null'):
            continue
        package, name = component.split('/', 1)
        result.add(package + '/' + (package + name if name.startswith('.') else name))
    return result


def appop(text):
    match = re.search(r'\bAPP_AUTO_START: (\w+)', text)
    require(match is not None, '无法读取 APP_AUTO_START 模式')
    return match.group(1)


def foreground(activities, component):
    """The resumed activity is exactly this component; dumpsys shortens a class inside its own package."""
    package, name = component.split('/')
    full = package + name if name.startswith('.') else name
    names = {full, full[len(package):]} if full.startswith(package + '.') else {full}
    return bool(re.search(r'\bmResumedActivity:[^\n]*(?:\s|\{)' + re.escape(package) + '/(?:'
                          + '|'.join(map(re.escape, names)) + r')(?=[\s}])', activities))


def glass_foreground(activities):
    return foreground(activities, PACKAGE + '/.MainActivity')


def package_enabled(text):
    match = re.search(r'User 0:([^\n]+)', text)
    return bool(match and 'installed=true' in match.group(1)
                and re.search(r'\benabled=[01]\b', match.group(1)))


def check_identity(tv, profile):
    """Reads only getprop; every tool runs this before any other command reaches the TV."""
    identity = {prop: tv('getprop ' + prop) for prop in profile['identity']}
    require(identity == profile['identity'], '设备身份与本地配置不符，已停止。')
    return identity


def snapshot(tv, profile, directory, phase):
    identity = check_identity(tv, profile)
    stock = profile['stock_home'].split('/')[0]
    commands = {
        'packages': 'pm list packages', 'disabled': 'pm list packages -d',
        'properties': 'getprop', 'global_settings': 'settings list global',
        'secure_settings': 'settings list secure', 'system_settings': 'settings list system',
        'home': 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME',
        'glass_package': 'dumpsys package ' + PACKAGE, 'stock_package': 'dumpsys package ' + stock,
        'services': 'settings get secure enabled_accessibility_services',
        'accessibility_enabled': 'settings get secure accessibility_enabled',
        'autostart': 'cmd appops get ' + PACKAGE + ' APP_AUTO_START',
        'adb': 'settings get global adb_enabled', 'activity': 'dumpsys activity activities',
        'boot_id': 'cat /proc/sys/kernel/random/boot_id', 'date': 'date +%F',
        'policy': STATUS, 'theme': 'cat ' + THEME_FILE,
        'apk_path': 'pm path ' + PACKAGE, 'sdk': 'getprop ro.build.version.sdk',
    }
    state = {'identity': identity}
    for key, command in commands.items():
        state[key] = tv(command)
    save(directory / (phase + '-state.json'), state)
    remote = state['apk_path'].removeprefix('package:')
    require(re.fullmatch(r'/data/app/[^\s]+/base\.apk', remote), '当前应用 APK 路径不完整；仅支持原包更新。')
    local = directory / (phase + '.apk')
    tv.pull(remote, local)
    state['apk_sha256'] = sha256(local)
    save(directory / (phase + '-apk.json'), {'sha256': state['apk_sha256']})
    return state


def verify(state, profile, baseline=None, artifact=None, *, updated_theme=None):
    packages = set(state['packages'].splitlines())
    disabled = set(state['disabled'].splitlines())
    try:
        theme = json.loads(state['theme'])
    except ValueError as error:
        raise RuntimeError('无法读取电视上的主题配置') from error
    require(isinstance(theme, dict), '电视主题配置必须是 JSON 对象')
    rules = policy(state['policy'])
    checks = {
        'original_default_home': state['home'].splitlines()[-1:] == [profile['stock_home']],
        'stock_home_enabled': package_enabled(state['stock_package']),
        'required_packages_enabled': all('package:' + p in packages and 'package:' + p not in disabled
                                         for p in profile['required_packages']),
        'expected_disabled_packages': disabled == {'package:' + p for p in profile['expected_disabled']},
        'accessibility_enabled': state['accessibility_enabled'] == '1',
        'helper_listed': PACKAGE + '/' + PACKAGE + '.HomeKeyService' in services(state['services']),
        'helper_bound': field(state['policy'], 'guard_bound') == 'true',
        'autostart_allowed': appop(state['autostart']) == 'allow',
        'adb_enabled': state['adb'] == '1',
        'expected_theme': all(key in theme and type(theme[key]) is type(value) and theme[key] == value
                              for key, value in profile['theme'].items()),
        'valid_policy': field(state['policy'], 'config_valid') == 'true',
    }
    if baseline:
        checks.update({
            'same_packages': packages == set(baseline['packages'].splitlines()),
            'same_disabled': disabled == set(baseline['disabled'].splitlines()),
            'same_helper_list': services(state['services']) == services(baseline['services']),
            'same_autostart': appop(state['autostart']) == appop(baseline['autostart']),
            'same_rules': rules == policy(baseline['policy']),
            'same_boot': state['boot_id'] == baseline['boot_id'],
        })
        if updated_theme is None:
            checks['same_theme'] = theme == json.loads(baseline['theme'])
        else:
            checks['updated_theme'] = (json.dumps(theme, sort_keys=True) ==
                                       json.dumps(updated_theme, sort_keys=True))
        # shortcut: date rollover cannot prove ledger continuity; report it as unverified.
        checks['usage_not_decreased'] = (int(field(state['policy'], 'used_ms')) >= int(field(baseline['policy'], 'used_ms'))
                                       if state['date'] == baseline['date'] else None)
    if artifact:
        checks.update({'installed_apk_matches': state['apk_sha256'] == artifact['sha256'],
            'installed_version_matches': bool(re.search(r'\bversionCode=' + str(artifact['version']) + r'\b', state['glass_package']))})
    return checks


def check_result(checks, directory, name):
    save(directory / (name + '-checks.json'), checks)
    failed = [key for key, ok in checks.items() if ok is False]
    require(not failed, '核验未通过：' + ', '.join(failed) + '；现场已保存，不会自动改设置。')
    skipped = [key for key, ok in checks.items() if ok is None]
    if skipped:
        print('未核验（日期已变化）：', ', '.join(skipped))


def inspect_apk(apk, sdk):
    manifest = android_tool(str(sdk / 'cmdline-tools/latest/bin/apkanalyzer'), 'manifest', 'print', str(apk))
    root = ET.fromstring(manifest)
    app = root.find('application')
    require(root.get('package') == PACKAGE and app is not None, '只能更新正式玻璃应用，不能安装预览包。')
    require(app.get(ANDROID + 'debuggable', 'false') == 'false', '拒绝 Debug APK')
    require(not any(n.get(ANDROID + 'name') == 'android.intent.category.HOME' for n in app.iter('category')),
            '拒绝声明 HOME 的 APK')
    require(not any(n.tag.startswith('uses-permission') and n.get(ANDROID + 'name') == 'android.permission.INTERNET'
                    for n in root),
            '拒绝带 INTERNET 权限的 APK')
    activity = next((n for n in app.iter('activity') if n.get(ANDROID + 'name') in
        ('.ViewingSettingsActivity', PACKAGE + '.ViewingSettingsActivity')), None)
    require(activity is not None and activity.get(ANDROID + 'exported') == 'false', '设置页必须不导出')
    return {'version': int(root.get(ANDROID + 'versionCode')),
            'min_sdk': int(root.find('uses-sdk').get(ANDROID + 'minSdkVersion')),
            'sha256': sha256(apk)}


def certificate(apk, sdk):
    result = android_tool(str(sdk / 'build-tools/34.0.0/apksigner'), 'verify', '--print-certs', str(apk))
    certs = re.findall(r'Signer #\d+ certificate SHA-256 digest: (\w+)', result)
    require(len(certs) == 1, '必须是已验证的单签名 APK')
    return certs[0]


def android_tool(*args):
    env = dict(os.environ)
    env.setdefault('JAVA_HOME', '/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home')
    return subprocess.check_output(args, env=env, text=True, timeout=30)


def push(tv_ip, apk, artifact):
    payload = apk.read_bytes()
    require(hashlib.sha256(payload).hexdigest() == artifact['sha256'], '安装包在核验后发生变化')
    url_path = '/' + secrets.token_hex(16) + '/update.apk'
    requests = []
    class Handler(BaseHTTPRequestHandler):
        def serve(self, body):
            if self.client_address[0] != tv_ip or self.path != url_path:
                self.send_error(404)
                return
            self.send_response(200)
            self.send_header('Content-Type', 'application/vnd.android.package-archive')
            self.send_header('Content-Length', str(len(payload)))
            self.end_headers()
            event = {'method': self.command, 'status': 200, 'completed': False}
            requests.append(event)
            if body:
                self.wfile.write(payload)
            event['completed'] = True
        def do_GET(self): self.serve(True)
        def do_HEAD(self): self.serve(False)
        def log_message(self, *args): pass
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as route:
        route.connect((tv_ip, 6553))
        local_ip = route.getsockname()[0]
    server = ThreadingHTTPServer((local_ip, 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        url = 'http://' + local_ip + ':' + str(server.server_port) + url_path
        print('请在电视上确认“主屏幕”的更新；不会自动替你选择确认。', flush=True)
        result = subprocess.run([os.fspath(PYTHON), '-I', str(ROOT / 'tools/tcast-push.py'),
            tv_ip, url, PACKAGE, '主屏幕', str(artifact['version']), '180'], timeout=190)
        require(result.returncode == 0, '多屏互动未确认成功；不自动重试，请核对现场和已安装版本。')
    finally:
        server.shutdown()
        server.server_close()
        save(apk.parent / 'transfer.json', {'requests': requests, 'http_server_closed': True})


def screenshot(tv, directory):
    remote = '/sdcard/cleanyourtv-deploy-' + secrets.token_hex(8) + '.png'
    try:
        tv('screencap -p ' + remote)
        local = directory / 'glass.png'
        tv.pull(remote, local)
        require(local.read_bytes().startswith(b'\x89PNG\r\n\x1a\n'), '截图为空或无效；请核对电视画面。')
    finally:
        tv('rm -f ' + remote)


def wait_for_glass(tv):
    for attempt in range(10):
        bound = field(tv(STATUS), 'guard_bound') == 'true'
        foreground = glass_foreground(tv('dumpsys activity activities'))
        if bound and foreground:
            break
        if attempt < 9:
            time.sleep(1)


def enable_app_library(tv, profile, directory, before):
    original = directory / 'before-theme.json'
    tv.pull(THEME_FILE, original)
    require(original.stat().st_size <= 65536, '原主题超过桌面的 64 KiB 读取上限')
    require(original.read_text(encoding='utf-8').strip() == before['theme'],
            '备份期间电视主题已变化，请重新检查')
    theme = json.loads(before['theme'])
    desired = dict(theme, **LIBRARY_FLAGS)
    changed = not all(theme.get(key) is True for key in LIBRARY_FLAGS)
    check_identity(tv, profile)
    if changed:
        candidate = directory / 'library-theme.json'
        with candidate.open('x', encoding='utf-8') as stream:
            os.chmod(candidate, 0o600)
            json.dump(desired, stream, ensure_ascii=False, allow_nan=False, separators=(',', ':'))
        require(candidate.stat().st_size <= 65536, '开启应用库后的主题超过桌面的 64 KiB 读取上限')
        # Stage beside config.json so rename is atomic. The legacy ADB shell does not return
        # the remote exit code: require the marker after both content checks and the rename.
        staged = THEME_FILE + '.' + secrets.token_hex(8) + '.tmp'
        try:
            tv.run('--push', str(candidate), staged)
            applied = tv(f'[ "$(sha256sum {staged} | cut -c1-64)" = {sha256(candidate)} ] && '
                         f'[ "$(sha256sum {THEME_FILE} | cut -c1-64)" = {sha256(original)} ] && '
                         f'mv -f {staged} {THEME_FILE} && echo applied')
            require(applied == 'applied', '主题传输、原文件比对或替换失败，请检查报告')
        except (Exception, KeyboardInterrupt):
            try:
                check_identity(tv, profile)
                require(tv('rm -f ' + staged + ' && echo removed') == 'removed', '清理失败')
            except Exception as cleanup_error:
                print(f'未能确认已清理电视临时文件 {staged}：{cleanup_error}', file=sys.stderr)
            raise

    # CLEAR_TASK | NEW_TASK creates MainActivity again even if its singleTask instance
    # was already visible. Force-stopping the package would interrupt the accessibility service.
    started = tv('am start -f 0x10008000 -a android.intent.action.MAIN -n ' + PACKAGE + '/.MainActivity')
    require('Activity not started' not in started, '主题已就绪，玻璃桌面未重新打开')
    wait_for_glass(tv)
    after = snapshot(tv, profile, directory, 'after')
    checks = verify(after, profile, before, updated_theme=desired)
    checks['same_apk'] = before['apk_sha256'] == after['apk_sha256']
    checks['glass_foreground'] = glass_foreground(after['activity'])
    check_result(checks, directory, 'after')
    return {'status': 'library_enabled' if changed else 'library_already_enabled',
            'manual_checks': ['用遥控器打开应用库，按确定切换首页显示']}


def execute(action, tv, profile, directory, artifact=None, sdk=None, installer=push):
    before = snapshot(tv, profile, directory, 'before')
    if action == 'enable-library':
        # Ignore drift only for the two flags this action is explicitly meant to set.
        other_keys = {key: value for key, value in profile['theme'].items() if key not in LIBRARY_FLAGS}
        baseline_profile = dict(profile, theme=other_keys)
        check_result(verify(before, baseline_profile), directory, 'before')
        return enable_app_library(tv, baseline_profile, directory, before)
    check_result(verify(before, profile), directory, 'before')
    if action == 'verify':
        return {'status': 'verified', 'manual_checks': ['原 PIN 与遥控器', 'HDMI 音画']}
    if before['apk_sha256'] == artifact['sha256']:
        check_result(verify(before, profile, artifact=artifact), directory, 'installed')
        return {'status': 'already_installed', 'installation_skipped': True}
    version = re.search(r'\bversionCode=(\d+)', before['glass_package'])
    require(version and artifact['version'] > int(version.group(1)), '拒绝降级或同版本不同内容；请先增加 versionCode。')
    require(26 <= artifact['min_sdk'] <= int(before['sdk']), 'APK 最低 SDK 与电视不兼容')
    require(certificate(directory / 'candidate.apk', sdk) == certificate(directory / 'before.apk', sdk),
            '签名证书与电视现有应用不匹配')
    installer(tv.env['TV_HOST'], directory / 'candidate.apk', artifact)
    check_identity(tv, profile)
    tv('am start -a android.intent.action.MAIN -n ' + PACKAGE + '/.MainActivity')
    wait_for_glass(tv)
    after = snapshot(tv, profile, directory, 'after')
    checks = verify(after, profile, before, artifact)
    checks['glass_foreground'] = glass_foreground(after['activity'])
    check_result(checks, directory, 'after')
    screenshot(tv, directory)
    return {'status': 'installed_and_verified', 'version': artifact['version'],
            'manual_checks': ['原 PIN 与遥控器', 'HDMI 音画']}


def check_target(host, port):
    """Only the address the user gave: one IPv4 host, never a default, range or scan."""
    require(host and 1 <= port <= 65535, '请指定电视 IPv4 地址和有效的 ADB 端口')
    try:
        ipaddress.IPv4Address(host)
    except ipaddress.AddressValueError as error:
        raise RuntimeError('电视地址必须是单个 IPv4 地址') from error


def validate_request(args):
    check_target(args.host, args.port)
    if args.action == 'install' and (not args.apk or not re.fullmatch(r'[0-9a-fA-F]{64}', args.sha256 or '')):
        raise RuntimeError('安装需要 APK 路径和已测试包的 64 位 SHA-256')
    if args.action != 'install' and (args.apk or args.sha256):
        raise RuntimeError('--apk 和 --sha256 仅用于 install')


def sync_library_profile(path, profile, directory):
    # A retry can finish this local step after a lost ADB connection or an interrupted run.
    path = path.resolve()
    current = load_profile(path)
    require(current['identity'] == profile['identity'], '本机设备身份已变化，请重新打开控制台')
    if not all(current['theme'].get(key) is True for key in LIBRARY_FLAGS):
        current['theme'].update(LIBRARY_FLAGS)
        # Keep the temporary file on the same volume, also for a custom --profile.
        staging_dir = directory if path.stat().st_dev == directory.stat().st_dev else path.parent
        pending = staging_dir / ('library-profile-' + secrets.token_hex(8) + '.tmp')
        try:
            save(pending, current)
            os.replace(pending, path)
        finally:
            pending.unlink(missing_ok=True)
    profile.update(current)


def run_request(args, profile):
    stamp = datetime.now(timezone(timedelta(hours=8))).strftime('%Y%m%d-%H%M%S') + '-' + secrets.token_hex(4)
    directory = WORK / 'deploy' / stamp
    directory.mkdir(parents=True, mode=0o700)
    os.chmod(directory.parent, 0o700)
    print('本机备份/报告：', directory, flush=True)
    try:
        save(directory / 'request.json', {'action': args.action, 'host': args.host, 'port': args.port})
        save(directory / 'profile.json', profile)
        artifact, sdk = None, None
        if args.action == 'install':
            payload = args.apk.read_bytes()
            require(0 < len(payload) < 524288, 'APK 大小必须小于 524288 字节')
            require(hashlib.sha256(payload).hexdigest() == args.sha256.lower(), 'APK 哈希与已测试结果不符')
            candidate = directory / 'candidate.apk'
            with open(candidate, 'xb') as stream:
                os.chmod(candidate, 0o600)
                stream.write(payload)
            sdk = Path(os.environ.get('ANDROID_HOME', '/opt/homebrew/share/android-commandlinetools'))
            artifact = inspect_apk(candidate, sdk)
            save(directory / 'artifact.json', artifact)
        result = execute(args.action, ProjectTV(args.host, args.port), profile, directory,
                         artifact, sdk)
        if args.action == 'enable-library':
            sync_library_profile(args.profile, profile, directory)
        save(directory / 'result.json', result)
        if args.action == 'enable-library':
            print('应用库已开启。请在玻璃桌面打开「应用库」，用方向键选应用，按确定勾选或取消。')
        else:
            print('完成：', result['status'])
            print('只报告自动核验；实体遥控器与 HDMI 音画仍需人工确认。')
        return 0
    except Exception as error:
        save(directory / 'result.json', {'status': 'failed', 'error': str(error),
            'automatic_settings_repair': False})
        print('已停止：', str(error))
        return 1


def console(options, profile):
    pinned = profile.get('tested_release', {})
    try:
        while True:
            print('\nGlass TV 部署控制台\n1. 检查电视（只读）\n2. 部署默认版本并核验'
                  '\n3. 部署其他已测试 APK\n4. 开启应用库（重新打开玻璃桌面）\n0. 退出')
            choice = input('选择操作 > ').strip()
            if choice == '0':
                return 0
            action = {'1': 'verify', '2': 'install', '3': 'install', '4': 'enable-library'}.get(choice)
            if action is None:
                print('请选择 1、2、3、4 或 0。')
                continue
            if choice == '2' and not pinned.get('apk'):
                print('本机尚未预填默认安装包，可选 3 指定已测试的 APK。')
                continue
            if choice == '4':
                print('将核验主题并重新打开玻璃桌面。首次修改主题时，手调的列数、动效、壁纸等可能恢复为主题值。')
            host = input('电视当前 IPv4（回车返回菜单） > ').strip()
            if not host:
                continue
            request = argparse.Namespace(action=action, host=host, port=options.port,
                profile=options.profile, apk=None, sha256=None)
            try:
                if choice == '2':
                    request.apk = options.profile.resolve().parent / pinned['apk']
                    request.sha256 = pinned.get('sha256')
                elif choice == '3':
                    path = input('APK 路径（回车返回菜单） > ').strip()
                    if not path:
                        continue
                    request.apk = Path(path).expanduser()
                    request.sha256 = input('已测试 APK 的 SHA-256 > ').strip()
                validate_request(request)
                run_request(request, profile)
            except (OSError, RuntimeError, ValueError) as error:
                print('已停止：', error)
    except EOFError:
        return 0
    except KeyboardInterrupt:
        print('\n控制台已退出。')
        return 130


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', nargs='?', choices=['console', 'verify', 'install', 'enable-library'],
        help='在终端省略操作时打开交互菜单')
    parser.add_argument('--host', help='明确指定的电视 IPv4；不扫描网络')
    parser.add_argument('--port', type=int, default=5555)
    parser.add_argument('--profile', type=Path, default=ROOT.parent / 'tv-device.json')
    parser.add_argument('--apk', type=Path)
    parser.add_argument('--sha256', help='已测试 APK 的预期 SHA-256；安装必须提供')
    args = parser.parse_args(argv)
    if args.action is None and not sys.stdin.isatty():
        parser.error('请选择 console、verify、install 或 enable-library')
    try:
        if args.action in (None, 'console'):
            require(not (args.host or args.apk or args.sha256), '控制台将在菜单内读取 IP 和 APK')
            require(1 <= args.port <= 65535, '请指定有效的 ADB 端口')
            profile = load_profile(args.profile)
            pinned = profile.get('tested_release', {})
            require(isinstance(pinned, dict) and all(isinstance(value, str) for value in pinned.values()),
                    '本地已测试 APK 配置格式无效')
            return console(args, profile)
        args.host = args.host if args.host is not None else os.environ.get('TV_HOST')
        validate_request(args)
        profile = load_profile(args.profile)
    except (OSError, RuntimeError, ValueError) as error:
        parser.error(str(error))
    return run_request(args, profile)


if __name__ == '__main__':
    raise SystemExit(main())

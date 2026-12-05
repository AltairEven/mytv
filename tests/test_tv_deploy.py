"""Deployment protection tests; all television, network and Android tools are simulated."""
import copy
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import Mock, patch
from urllib.parse import urlparse

SPEC = importlib.util.spec_from_file_location('tv_deploy', Path(__file__).resolve().parents[1] / 'tools/tv-deploy.py')
deploy = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(deploy)


def fixture():
    profile = {'identity': {'ro.product.model': 'test-model', 'ro.build.version.sdk': '28'},
        'stock_home': 'org.example.stock/.MainActivity', 'required_packages': ['org.example.stock', deploy.PACKAGE],
        'expected_disabled': [], 'theme': {'key_filter': True, 'consume_volume_keys': False}}
    rules = {'version': 2, 'enabled': True, 'days': [
        {'controlled': '18:00-21:00', 'outside': 'deny', 'mode': 'quota', 'windows': '', 'quotaMinutes': 60}
        for _ in range(7)]}
    state = {'identity': profile['identity'], 'sdk': '28',
        'packages': 'package:org.example.stock\npackage:com.gathin.tvhome', 'disabled': '',
        'home': profile['stock_home'], 'stock_package': 'User 0: installed=true hidden=false enabled=0',
        'glass_package': 'versionCode=18 minSdk=26', 'services': 'com.gathin.tvhome/.HomeKeyService:org.example.voice/.Service',
        'accessibility_enabled': '1', 'autostart': 'APP_AUTO_START: allow; time=+1h ago', 'adb': '1',
        'activity': 'mResumedActivity: ActivityRecord{com.gathin.tvhome/.MainActivity}',
        'boot_id': 'test-boot', 'date': '2026-11-02', 'theme': json.dumps(profile['theme']),
        'policy': 'Result: Bundle[{guard_bound=true, config_valid=true, used_ms=60000, policy_json=' + json.dumps(rules) + '}]',
        'apk_sha256': 'old'}
    return profile, state


class VerificationTests(unittest.TestCase):
    def test_profile_identity_is_a_nonempty_map_of_plain_property_names(self):
        profile = fixture()[0]
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / 'tv-device.json'
            for identity, valid in [(profile['identity'], True), ({}, False),
                                    ({'ro.product.model; reboot': 'x'}, False), ({'ro.build.version.sdk': 28}, False)]:
                path.write_text(json.dumps(dict(profile, identity=identity)))
                if valid:
                    self.assertEqual(deploy.load_profile(path)['identity'], identity)
                else:
                    self.assertRaises(RuntimeError, deploy.load_profile, path)
        deploy.load_profile(deploy.ROOT / 'examples/tv-device.example.json')

    def test_glass_foreground_requires_the_exact_main_activity(self):
        for component in ('com.gathin.tvhome/.MainActivity', 'com.gathin.tvhome/com.gathin.tvhome.MainActivity'):
            with self.subTest(component=component):
                self.assertTrue(deploy.glass_foreground('mResumedActivity: ActivityRecord{abc u0 ' + component + ' t1}'))
        for component in ('com.gathin.tvhome/.ViewingSettingsActivity', 'com.gathin.tvhome/.LauncherSettingsActivity',
                          'com.gathin.tvhome/.MainActivityExtra', 'com.gathin.tvhome.preview/.MainActivity',
                          'org.example.com.gathin.tvhome/.MainActivity'):
            with self.subTest(component=component):
                self.assertFalse(deploy.glass_foreground('mResumedActivity: ActivityRecord{abc u0 ' + component + ' t1}'))
        self.assertFalse(deploy.glass_foreground('mResumedActivity: ActivityRecord{org.example/.MainActivity}\n'
                                               'old activity: com.gathin.tvhome/.MainActivity'))

    def test_foreground_matches_a_configured_component_in_either_printed_form(self):
        resumed = lambda component: 'mResumedActivity: ActivityRecord{abc u0 ' + component + ' t1}'
        for component, printed in [('org.example/org.example.ui.Home', 'org.example/.ui.Home'),
                                   ('org.example/.ui.Home', 'org.example/org.example.ui.Home'),
                                   ('org.example/other.pkg.Home', 'org.example/other.pkg.Home')]:
            self.assertTrue(deploy.foreground(resumed(printed), component))
        self.assertFalse(deploy.foreground(resumed('org.example/.ui.HomeExtra'), 'org.example/.ui.Home'))
        self.assertFalse(deploy.foreground(resumed('org.example.other/.ui.Home'), 'org.example/.ui.Home'))

    def test_binding_labels_and_appop_elapsed_times_do_not_define_binding_or_permission(self):
        profile, before = fixture(); after = copy.deepcopy(before)
        after['autostart'] = 'APP_AUTO_START: allow; time=+2s ago'
        after['services'] = 'org.example.voice/org.example.voice.Service:com.gathin.tvhome/com.gathin.tvhome.HomeKeyService'
        self.assertTrue(all(deploy.verify(after, profile, before).values()))

    def test_helper_in_list_is_not_proof_of_binding(self):
        profile, state = fixture()
        state['policy'] = state['policy'].replace('guard_bound=true', 'guard_bound=false')
        checks = deploy.verify(state, profile)
        self.assertTrue(checks['helper_listed']); self.assertFalse(checks['helper_bound'])

    def test_configuration_drift_is_reported_without_repair(self):
        profile, before = fixture(); after = copy.deepcopy(before)
        after.update(packages=after['packages'] + '\npackage:org.example.extra', services='org.example.voice/.Service',
                     autostart='APP_AUTO_START: deny', boot_id='new-boot', adb='0')
        after['policy'] = after['policy'].replace('"enabled": true', '"enabled": false')
        checks = deploy.verify(after, profile, before)
        for key in ('same_packages', 'same_helper_list', 'same_autostart', 'same_boot', 'same_rules', 'adb_enabled'):
            self.assertFalse(checks[key], key)

    def test_usage_can_increase_but_cannot_reset_on_same_date(self):
        profile, before = fixture(); after = copy.deepcopy(before)
        after['policy'] = after['policy'].replace('used_ms=60000', 'used_ms=61000')
        self.assertTrue(deploy.verify(after, profile, before)['usage_not_decreased'])
        after['policy'] = after['policy'].replace('used_ms=61000', 'used_ms=0')
        self.assertFalse(deploy.verify(after, profile, before)['usage_not_decreased'])
        after['date'] = '2026-11-03'
        self.assertIsNone(deploy.verify(after, profile, before)['usage_not_decreased'])

    def test_invalid_provider_response_never_counts_as_verification(self):
        profile, state = fixture()
        for invalid in ('', 'Error: provider missing', 'Result: Bundle[Exception]', 'Result: Bundle[{}]'):
            with self.subTest(invalid=invalid), self.assertRaises(RuntimeError):
                deploy.verify(dict(state, policy=invalid), profile)

    def test_error_words_inside_a_successful_status_do_not_fail_verification(self):
        profile, state = fixture()
        state['policy'] = state['policy'].replace('Bundle[{', 'Bundle[{guard_recent_windows=[1 org.example/.ErrorActivity], ', 1)
        self.assertTrue(all(deploy.verify(state, profile).values()))

    def test_unreadable_theme_is_reported_plainly(self):
        profile, state = fixture(); state['theme'] = 'cat: /sdcard/Android/data/x/files/config.json: No such file or directory'
        with self.assertRaisesRegex(RuntimeError, '主题配置'): deploy.verify(state, profile)

    def test_theme_boolean_does_not_accept_an_integer(self):
        profile, state = fixture(); state['theme'] = '{"key_filter":1,"consume_volume_keys":false}'
        self.assertFalse(deploy.verify(state, profile)['expected_theme'])

    def test_snapshot_stops_on_wrong_target_before_other_queries_or_pull(self):
        profile, state = fixture(); tv = Mock(return_value='wrong')
        with tempfile.TemporaryDirectory() as directory, self.assertRaises(RuntimeError):
            deploy.snapshot(tv, profile, Path(directory), 'before')
        tv.pull.assert_not_called()
        self.assertTrue(all(c.args[0].startswith('getprop ') for c in tv.call_args_list))


class WorkflowTests(unittest.TestCase):
    def run_workflow(self, action='install', change=None, installer=None):
        profile, before = fixture(); after = copy.deepcopy(before)
        after.update(apk_sha256='new', glass_package='versionCode=19 minSdk=26')
        artifact = {'version': 19, 'min_sdk': 26, 'sha256': 'new'}
        if change: change(before, after, artifact)
        tv = Mock(); tv.env = {'TV_HOST': '192.0.2.10'}
        tv.side_effect = lambda c: profile['identity'].get(c.removeprefix('getprop '), '') if c.startswith('getprop ') else (
            after['policy'] if c == deploy.STATUS
            else after['activity'] if c == 'dumpsys activity activities' else '')
        installer = installer or Mock()
        with tempfile.TemporaryDirectory() as folder, patch.object(deploy, 'snapshot', side_effect=[before, after]), \
                patch.object(deploy, 'certificate', return_value='same-cert'), patch.object(deploy, 'screenshot') as screen, \
                patch.object(deploy.time, 'sleep'):
            directory = Path(folder)
            result = deploy.execute(action, tv, profile, directory, artifact, Path('/sdk'), installer=installer)
            reports = {p.name: json.loads(p.read_text()) for p in directory.glob('*.json')}
        return result, tv, installer, screen, reports

    def test_successful_update_only_installs_and_launches_without_writing_configuration(self):
        result, tv, installer, screen, reports = self.run_workflow()
        self.assertEqual(result['status'], 'installed_and_verified')
        installer.assert_called_once(); screen.assert_called_once()
        self.assertTrue(all(reports['after-checks.json'].values()))
        commands = [c.args[0] for c in tv.call_args_list]
        self.assertEqual(sum(c.startswith('am start ') for c in commands), 1)
        self.assertFalse(any(k in c for c in commands for k in ('settings put', '--method policy', 'pm disable', 'provision')))

    def test_already_installed_skips_installation_and_launch(self):
        result, tv, installer, screen, _ = self.run_workflow(change=lambda b, a, x: b.update(apk_sha256='new', glass_package='versionCode=19'))
        self.assertEqual(result['status'], 'already_installed')
        installer.assert_not_called(); tv.assert_not_called(); screen.assert_not_called()

    def test_verify_is_read_only_and_never_uses_installer_or_screenshot(self):
        result, tv, installer, screen, _ = self.run_workflow(action='verify')
        self.assertEqual(result['status'], 'verified')
        tv.assert_not_called(); installer.assert_not_called(); screen.assert_not_called()

    def test_rejects_downgrade_same_version_changes_and_incompatible_sdk(self):
        for edit in (lambda b,a,x: x.update(version=17), lambda b,a,x: x.update(version=18),
                     lambda b,a,x: x.update(min_sdk=29)):
            installer = Mock()
            with self.subTest(edit=edit), self.assertRaises(RuntimeError): self.run_workflow(change=edit, installer=installer)
            installer.assert_not_called()

    def test_signature_mismatch_prevents_install(self):
        profile, before = fixture(); installer = Mock()
        with tempfile.TemporaryDirectory() as folder, patch.object(deploy, 'snapshot', return_value=before), \
                patch.object(deploy, 'certificate', side_effect=['new-cert', 'old-cert']), self.assertRaises(RuntimeError):
            deploy.execute('install', Mock(), profile, Path(folder), {'version':19,'min_sdk':26,'sha256':'new'},
                           Path('/sdk'), installer=installer)
        installer.assert_not_called()

    def test_failed_backup_prevents_install(self):
        profile, _ = fixture(); installer = Mock()
        with tempfile.TemporaryDirectory() as folder, patch.object(deploy, 'snapshot', side_effect=RuntimeError('pull failed')), \
                self.assertRaises(RuntimeError):
            deploy.execute('install', Mock(), profile, Path(folder), installer=installer)
        installer.assert_not_called()

    def test_install_failure_or_post_install_drift_does_not_trigger_repair(self):
        for error in (RuntimeError('denied'), subprocess.TimeoutExpired('tool', 190)):
            with self.subTest(error=error), self.assertRaises(type(error)):
                self.run_workflow(installer=Mock(side_effect=error))
        with self.assertRaisesRegex(RuntimeError, 'same_rules'):
            self.run_workflow(change=lambda b,a,x: a.update(policy=a['policy'].replace('"enabled": true','"enabled": false')))


    def test_pin_page_cannot_pass_post_install_foreground_verification(self):
        with self.assertRaisesRegex(RuntimeError, 'glass_foreground'):
            self.run_workflow(change=lambda b,a,x: a.update(
                activity='mResumedActivity: ActivityRecord{com.gathin.tvhome/.ViewingSettingsActivity}'))

    def test_readiness_waits_for_both_main_activity_and_bound_helper(self):
        profile, before = fixture(); after = copy.deepcopy(before)
        after.update(apk_sha256='new', glass_package='versionCode=19 minSdk=26')
        status = iter([after['policy'].replace('guard_bound=true','guard_bound=false'), after['policy'], after['policy']])
        activity = iter([after['activity'], 'mResumedActivity: ActivityRecord{com.gathin.tvhome/.ViewingSettingsActivity}', after['activity']])
        def response(command):
            if command == deploy.STATUS: return next(status)
            if command == 'dumpsys activity activities': return next(activity)
            if command.startswith('getprop '): return profile['identity'].get(command[8:], '')
            return ''
        tv = Mock(side_effect=response); tv.env = {'TV_HOST':'192.0.2.10'}
        with tempfile.TemporaryDirectory() as folder, patch.object(deploy,'snapshot',side_effect=[before,after]), \
                patch.object(deploy,'certificate',return_value='same'), patch.object(deploy,'screenshot'), \
                patch.object(deploy.time,'sleep') as sleep:
            result = deploy.execute('install',tv,profile,Path(folder),{'sha256':'new','version':19,'min_sdk':26},
                                    Path('/sdk'),installer=Mock())
        self.assertEqual(result['status'],'installed_and_verified')
        self.assertEqual(sleep.call_count,2)
        self.assertEqual(sum(c.args[0] == deploy.STATUS for c in tv.call_args_list),3)
        self.assertEqual(sum(c.args[0] == 'dumpsys activity activities' for c in tv.call_args_list),3)


class LibraryTests(unittest.TestCase):
    """Exercise menu 4 and the CLI against a local file standing in for the live theme."""

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.profile, self.state = fixture()
        self.profile_file = self.root / 'tv-device.json'
        deploy.save(self.profile_file, self.profile)
        self.theme = self.root / 'config.json'
        self.original = dict(self.profile['theme'], app_library=False,
                             hidden_apps=['org.example.hidden'], app_labels=['org.example.player=播放器'],
                             extension={'rows': [1, True]})
        self.theme.write_text(json.dumps(self.original, ensure_ascii=False, indent=2) + '\n')
        self.tv = Mock(side_effect=self.shell)
        self.tv.pull.side_effect = lambda remote, local: shutil.copyfile(self.root / remote, local)
        self.tv.run.side_effect = self.upload
        for obj, name, value in ((deploy, 'WORK', self.root / 'work'), (deploy, 'THEME_FILE', 'config.json'),
                                 (deploy, 'ProjectTV', Mock(return_value=self.tv)),
                                 (deploy, 'snapshot', Mock(side_effect=self.snapshot)),
                                 (deploy, 'push', Mock(side_effect=AssertionError('unexpected installer'))),
                                 (deploy.time, 'sleep', Mock()), (deploy.sys, 'stdout', io.StringIO())):
            p = patch.object(obj, name, value)
            p.start()
            self.addCleanup(p.stop)

    def snapshot(self, tv, profile, directory, phase):
        deploy.check_identity(tv, profile)
        state = dict(self.state, theme=self.theme.read_text().strip())
        deploy.save(directory / (phase + '-state.json'), state)
        return state

    def upload(self, flag, local, remote):
        self.assertEqual(flag, '--push')
        self.assertEqual((Path(local).parent / 'before-theme.json').read_bytes(), self.theme.read_bytes())
        shutil.copyfile(local, self.root / remote)

    def shell(self, command):
        if command.startswith('getprop '):
            return self.profile['identity'].get(command[8:], '')
        if command == deploy.STATUS:
            return self.state['policy']
        if command == 'dumpsys activity activities':
            return self.state['activity']
        if command == 'am start -f 0x10008000 -a android.intent.action.MAIN -n ' + deploy.PACKAGE + '/.MainActivity':
            return 'Starting: Intent'
        if command.startswith(('[ "$(sha256sum ', 'rm -f config.json.')):
            # Execute the same check/rename/cleanup commands on temporary files, never via ADB.
            if not shutil.which('sha256sum'):
                command = 'sha256sum() { shasum -a 256 "$@"; }\n' + command
            return subprocess.run(['sh', '-c', command], cwd=self.root, capture_output=True,
                                  text=True).stdout.strip()
        self.fail('unexpected command: ' + command)

    def enable(self):
        return deploy.main(['enable-library', '--host', '192.0.2.10', '--profile', str(self.profile_file)])

    def test_menu_enables_selection_and_repeat_preserves_files(self):
        with patch('builtins.input', side_effect=['4', '192.0.2.10', '0']):
            self.assertEqual(deploy.main(['console', '--profile', str(self.profile_file)]), 0)
        self.assertIn('应用库已开启', deploy.sys.stdout.getvalue())
        self.assertEqual(json.loads(self.theme.read_bytes()), dict(self.original, **deploy.LIBRARY_FLAGS))
        expected = dict(self.profile, theme=dict(self.profile['theme'], **deploy.LIBRARY_FLAGS))
        self.assertEqual(deploy.load_profile(self.profile_file), expected)
        self.assertEqual(self.profile_file.stat().st_mode & 0o777, 0o600)
        self.assertEqual(self.enable(), 0)
        self.tv.run.assert_called_once()
        statuses = {json.loads(p.read_text())['status'] for p in deploy.WORK.glob('deploy/*/result.json')}
        self.assertEqual(statuses, {'library_enabled', 'library_already_enabled'})

    def test_partial_upload_or_concurrent_edit_preserves_live_theme_and_profile(self):
        for concurrent in (False, True):
            with self.subTest(concurrent=concurrent):
                before = self.theme.read_bytes()
                edited = before + b' '
                def bad_upload(flag, local, staged):
                    if concurrent:
                        self.upload(flag, local, staged)
                        self.theme.write_bytes(edited)
                    else:
                        (self.root / staged).write_bytes(b'partial')
                self.tv.run.side_effect = bad_upload
                self.assertEqual(self.enable(), 1)
                self.assertEqual(self.theme.read_bytes(), edited if concurrent else before)
                self.assertEqual(deploy.load_profile(self.profile_file), self.profile)
                self.assertEqual(list(self.root.glob('config.json.*.tmp')), [])
                self.assertFalse(any(c.args[0].startswith('am start') for c in self.tv.call_args_list))

    def test_failed_after_check_can_resume_without_rewriting_the_theme(self):
        self.state['activity'] = 'mResumedActivity: ActivityRecord{org.example/.Player}'
        self.assertEqual(self.enable(), 1)
        self.assertEqual(json.loads(self.theme.read_bytes()), dict(self.original, **deploy.LIBRARY_FLAGS))
        self.assertEqual(deploy.load_profile(self.profile_file), self.profile)
        self.state['activity'] = fixture()[1]['activity']
        self.assertEqual(self.enable(), 0)
        self.tv.run.assert_called_once()
        self.assertTrue(deploy.load_profile(self.profile_file)['theme']['app_library_selection'])

    def test_readback_checks_unknown_fields_and_requires_real_boolean_switches(self):
        for altered in ({'extension': {'rows': [True, 1]}}, {'app_library_selection': 1}):
            with self.subTest(altered=altered):
                self.theme.write_text(json.dumps(self.original))
                def snapshot(tv, profile, directory, phase):
                    if phase == 'after':
                        live = json.loads(self.theme.read_bytes())
                        self.theme.write_text(json.dumps(dict(live, **altered)))
                    return self.snapshot(tv, profile, directory, phase)
                deploy.snapshot.side_effect = snapshot
                self.assertEqual(self.enable(), 1)
                self.assertIn('updated_theme', deploy.sys.stdout.getvalue())
                self.assertEqual(deploy.load_profile(self.profile_file), self.profile)

    def test_invalid_theme_unrelated_drift_and_failed_backup_block_all_writes(self):
        for raw in ('[false]', '{', '{}', json.dumps(dict(self.original, label='x' * 65536))):
            with self.subTest(raw=raw[:10]):
                self.theme.write_text(raw)
                self.assertEqual(self.enable(), 1)
        self.theme.write_text(json.dumps(self.original))
        self.tv.pull.side_effect = OSError('backup failed')
        self.assertEqual(self.enable(), 1)
        self.tv.run.assert_not_called()
        self.assertEqual(deploy.load_profile(self.profile_file), self.profile)
        self.assertFalse(any(c.args[0].startswith('am start') for c in self.tv.call_args_list))


class ConsoleTests(unittest.TestCase):
    def test_console_uses_the_entered_host_and_can_check_again_after_a_failure(self):
        profile, _ = fixture()
        responses = ['1', '', '1', 'not-an-ip', '1', '192.0.2.10', '1', '192.0.2.11', '0']
        with patch.dict(deploy.os.environ, {'TV_HOST': '192.0.2.99'}), \
                patch.object(deploy, 'load_profile', return_value=profile), \
                patch.object(deploy, 'run_request', side_effect=[1, 0]) as run, \
                patch('builtins.input', side_effect=responses), patch('sys.stdout', new_callable=io.StringIO):
            self.assertEqual(deploy.main(['console', '--port', '15555']), 0)
        requests = [call.args[0] for call in run.call_args_list]
        self.assertEqual([(r.action, r.host, r.port) for r in requests],
            [('verify', '192.0.2.10', 15555), ('verify', '192.0.2.11', 15555)])
        self.assertTrue(all(r.apk is None and r.sha256 is None for r in requests))

    def test_console_only_asks_for_ip_for_default_apk_and_requires_hash_for_another_apk(self):
        profile, _ = fixture()
        profile['tested_release'] = {'apk': 'release.apk', 'sha256': 'a' * 64}
        responses = ['2', '192.0.2.10', '3', '192.0.2.10', 'new release.apk', '',
            '3', '192.0.2.10', 'new release.apk', 'b' * 64, '0']
        with tempfile.TemporaryDirectory() as folder, patch.object(deploy, 'load_profile', return_value=profile), \
                patch.object(deploy, 'run_request') as run, patch('builtins.input', side_effect=responses) as prompt, \
                patch('sys.stdout', new_callable=io.StringIO):
            self.assertEqual(deploy.main(['console', '--profile', str(Path(folder) / 'profile.json')]), 0)
        requests = [call.args[0] for call in run.call_args_list]
        self.assertEqual([(r.action, r.apk, r.sha256) for r in requests],
            [('install', Path(folder).resolve() / 'release.apk', 'a' * 64),
             ('install', Path('new release.apk'), 'b' * 64)])
        self.assertEqual([call.args[0] for call in prompt.call_args_list[:3]],
            ['选择操作 > ', '电视当前 IPv4（回车返回菜单） > ', '选择操作 > '])

    def test_console_default_does_not_use_a_changed_build(self):
        profile, _ = fixture()
        profile['tested_release'] = {'apk': 'release.apk', 'sha256': 'a' * 64}
        with tempfile.TemporaryDirectory() as folder, patch.object(deploy, 'WORK', Path(folder) / 'work'), \
                patch.object(deploy, 'load_profile', return_value=profile), patch.object(deploy, 'ProjectTV') as tv, \
                patch('builtins.input', side_effect=['2', '192.0.2.10', '0']), \
                patch('sys.stdout', new_callable=io.StringIO) as output:
            (Path(folder) / 'release.apk').write_bytes(b'unverified build')
            self.assertEqual(deploy.main(['console', '--profile', str(Path(folder) / 'profile.json')]), 0)
            tv.assert_not_called()
            self.assertIn('APK 哈希与已测试结果不符', output.getvalue())


class ArtifactAndServerTests(unittest.TestCase):
    def manifest(self, extra='', app_extra='', attributes=''):
        return ('<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.gathin.tvhome" android:versionCode="19">'
            '<uses-sdk android:minSdkVersion="26"/>' + extra + '<application ' + attributes + '>'
            '<activity android:name=".ViewingSettingsActivity" android:exported="false"/>' + app_extra + '</application></manifest>')

    def test_manifest_allows_home_query_but_rejects_home_registration_and_unsafe_variants(self):
        with tempfile.TemporaryDirectory() as folder:
            apk = Path(folder) / 'candidate.apk'; apk.write_bytes(b'candidate')
            query = '<queries><intent><category android:name="android.intent.category.HOME"/></intent></queries>'
            with patch.object(deploy.subprocess, 'check_output', return_value=self.manifest(extra=query)):
                self.assertEqual(deploy.inspect_apk(apk, Path('/sdk'))['version'],19)
            for xml in (self.manifest(app_extra='<activity><intent-filter><category android:name="android.intent.category.HOME"/></intent-filter></activity>'),
                        self.manifest(extra='<uses-permission-sdk-23 android:name="android.permission.INTERNET"/>'),
                        self.manifest(attributes='android:debuggable="true"'),
                        self.manifest().replace('package="com.gathin.tvhome"','package="com.gathin.tvhome.preview"'),
                        self.manifest().replace('exported="false"','exported="true"')):
                with self.subTest(xml=xml), patch.object(deploy.subprocess, 'check_output', return_value=xml), self.assertRaises(RuntimeError):
                    deploy.inspect_apk(apk,Path('/sdk'))

    def test_server_serves_only_expected_tv_and_path_and_closes_after_failure(self):
        for outcome in (Mock(returncode=0), Mock(returncode=1), subprocess.TimeoutExpired('tool',190)):
            with self.subTest(outcome=outcome), tempfile.TemporaryDirectory() as folder:
                apk=Path(folder)/'candidate.apk'; apk.write_bytes(b'verified')
                server=Mock();server.server_port=12345
                captured=[]
                def make_server(address, handler): captured.append(handler);return server
                def run(command, **kwargs):
                    route=urlparse(command[4]).path
                    for ip,path,allowed in (('192.0.2.10',route,True),('192.0.2.11',route,False),('192.0.2.10','/',False)):
                        handler=object.__new__(captured[0]);handler.client_address=(ip,1);handler.path=path
                        handler.command='GET'
                        handler.wfile=io.BytesIO();handler.send_error=Mock();handler.send_response=Mock()
                        handler.send_header=Mock();handler.end_headers=Mock();handler.do_GET()
                        self.assertEqual(handler.wfile.getvalue(),b'verified' if allowed else b'')
                        if not allowed:handler.send_error.assert_called_once_with(404)
                    if isinstance(outcome,Exception):raise outcome
                    return outcome
                with patch.object(deploy.socket,'socket') as sock, patch.object(deploy,'ThreadingHTTPServer',side_effect=make_server), \
                        patch.object(deploy.threading,'Thread'), patch.object(deploy.subprocess,'run',side_effect=run):
                    sock.return_value.__enter__.return_value.getsockname.return_value=('192.0.2.20',123)
                    try:deploy.push('192.0.2.10',apk,{'sha256':deploy.sha256(apk),'version':19})
                    except (RuntimeError,subprocess.TimeoutExpired):
                        self.assertNotEqual(getattr(outcome,'returncode',None),0)
                server.shutdown.assert_called_once();server.server_close.assert_called_once()
                transfer=json.loads((apk.parent/'transfer.json').read_text())
                self.assertTrue(transfer['http_server_closed'])
                self.assertEqual(transfer['requests'],[{'method':'GET','status':200,'completed':True}])

    def test_bad_hash_fails_before_connecting_or_installing(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(deploy,'WORK',Path(folder)/'work'), \
                patch.object(deploy,'load_profile',return_value=fixture()[0]), patch.object(deploy,'ProjectTV') as tv, \
                patch.object(deploy,'push') as push:
            apk=Path(folder)/'candidate.apk';apk.write_bytes(b'not-tested')
            self.assertEqual(deploy.main(['install','--host','192.0.2.10','--apk',str(apk),'--sha256','0'*64]),1)
            tv.assert_not_called();push.assert_not_called()
            result=json.loads(next((Path(folder)/'work/deploy').glob('*/result.json')).read_text())
            self.assertEqual(result['status'],'failed')

    def test_private_report_is_not_world_readable(self):
        with tempfile.TemporaryDirectory() as folder:
            path=Path(folder)/'report.json';deploy.save(path,{'ok':True})
            self.assertEqual(path.stat().st_mode & 0o777,0o600)
            with self.assertRaises(FileExistsError):deploy.save(path,{})

    def test_cli_never_connects_with_missing_host_or_invalid_install_parameters(self):
        with patch.dict(deploy.os.environ,{},clear=True), patch.object(deploy,'ProjectTV') as tv:
            for args in (['verify'], ['verify','--host','all'], ['verify','--host','192.0.2.10','--port','0'],
                         ['install','--host','192.0.2.10'], ['verify','--host','192.0.2.10','--sha256','0'*64]):
                with self.subTest(args=args), self.assertRaises(SystemExit):deploy.main(args)
            tv.assert_not_called()

    def test_adb_failure_is_not_retried_and_raw_stderr_is_not_printed(self):
        tv=deploy.ProjectTV('192.0.2.10',5555)
        with patch.object(deploy,'PYTHON',Path('/missing/python')), patch.object(deploy.subprocess,'run') as run:
            with self.assertRaisesRegex(RuntimeError,'本机环境未就绪'):tv('getprop ro.product.model')
            run.assert_not_called()
        with patch.object(deploy.Path,'exists',return_value=True), \
                patch.object(deploy.subprocess,'run',return_value=Mock(returncode=1,stderr='private transport detail')) as run:
            with self.assertRaisesRegex(RuntimeError,'ADB 命令失败'):tv('getprop ro.product.model')
            run.assert_called_once()
            self.assertEqual(run.call_args.kwargs['env']['TV_HOST'],'192.0.2.10')

    def test_screenshot_removes_only_its_unique_file_even_if_pull_fails(self):
        tv=Mock();tv.pull.side_effect=RuntimeError('pull failed')
        with tempfile.TemporaryDirectory() as folder, self.assertRaises(RuntimeError):
            deploy.screenshot(tv,Path(folder))
        commands=[c.args[0] for c in tv.call_args_list]
        self.assertEqual(len(commands),2)
        self.assertRegex(commands[0],r'^screencap -p /sdcard/cleanyourtv-deploy-[a-f0-9]+\.png$')
        self.assertEqual(commands[1],'rm -f '+commands[0].removeprefix('screencap -p '))


if __name__ == '__main__': unittest.main()

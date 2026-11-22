"""Offline contract checks; this suite never imports or calls the real TV client."""
import importlib.util
import json
from pathlib import Path
import shlex
import stat
import tempfile
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location('switch_desktop', Path(__file__).resolve().parents[1] / 'tools/switch-desktop.py')
switch = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(switch)
HELPER = 'com.gathin.tvhome/.HomeKeyService'
OTHERS = 'voice.service/A:::::other.service/B'
PROFILE = {'identity': {'ro.product.model': 'test-model', 'ro.build.version.sdk': '28'},
           'stock_home': 'org.example.stock/.MainActivity'}


class FakeTV:
    def __init__(self, services=OTHERS + ':' + HELPER, enabled='1'):
        self.services, self.enabled = services, enabled
        self.model = 'test-model'
        self.home = 'org.example.stock/.MainActivity'
        self.package_present = True
        self.bound = True
        self.fail_start = False
        self.concurrent_change = False
        self.ignore_global = False
        self.service_writes = 0
        self.fail_service_write = None
        self.foreground = 'org.example.stock/.MainActivity'
        self.calls = []

    def __call__(self, command):
        self.calls.append(command)
        if command == 'getprop ro.product.model': return self.model
        if command == 'getprop ro.build.version.sdk': return '28'
        if command.startswith('cmd package resolve-activity'): return self.home
        if command == 'pm path com.gathin.tvhome':
            return 'package:/data/app/glass/base.apk' if self.package_present else ''
        if command == 'settings get secure enabled_accessibility_services': return self.services
        if command == 'settings get secure accessibility_enabled': return self.enabled
        if command.startswith('settings put secure enabled_accessibility_services '):
            self.service_writes += 1
            if self.service_writes == self.fail_service_write:
                raise RuntimeError('Simulated transport failure before write')
            self.services = shlex.split(command)[-1]
            return ''
        if command.startswith('settings put secure accessibility_enabled '):
            if not self.ignore_global: self.enabled = shlex.split(command)[-1]
            return ''
        if command == 'settings delete secure enabled_accessibility_services':
            self.services = 'null'
            return ''
        if command == 'settings delete secure accessibility_enabled':
            self.enabled = 'null'
            return ''
        if command.startswith('am start '):
            if self.concurrent_change: self.services += ':new.service/C'
            if self.fail_start: return 'Error: Activity not found'
            self.foreground = command.split()[-1]
            return 'Starting: Intent'
        if command == 'dumpsys activity activities':
            return 'mResumedActivity: ActivityRecord{x u0 ' + self.foreground + ' t1}'
        if command == 'dumpsys accessibility':
            return ('Service[label=Home button, feedbackType=FEEDBACK_GENERIC]'
                    if self.bound and HELPER in self.services and self.enabled == '1' else '')
        raise AssertionError('Unexpected command: ' + command)


class SwitchDesktopTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.backup_root = Path(self.temp.name)

    def run_switch(self, mode, tv):
        return switch.switch_to(mode, tv, self.backup_root, PROFILE, pause=lambda _: None)

    def test_stock_home_is_started_and_matched_by_its_configured_activity(self):
        home = 'org.example.stock/org.example.stock.ui.Launcher'
        tv = FakeTV(); tv.home = home
        switch.switch_to('stock', tv, self.backup_root, dict(PROFILE, stock_home=home), pause=lambda _: None)
        self.assertEqual(tv.foreground, home)
        self.assertIn('am start -a android.intent.action.MAIN -n ' + home, tv.calls)

    def test_stock_removes_only_our_helper_and_saves_private_backup(self):
        tv = FakeTV()
        path = self.run_switch('stock', tv)
        self.assertEqual(tv.services, OTHERS)
        self.assertEqual(tv.enabled, '1')
        self.assertEqual(tv.foreground, 'org.example.stock/.MainActivity')
        self.assertEqual(json.loads((path / 'state.json').read_text())['enabled_accessibility_services'], OTHERS + ':' + HELPER)
        self.assertEqual(stat.S_IMODE((path / 'state.json').stat().st_mode), 0o600)

    def test_stock_with_no_helpers_preserves_unset_settings(self):
        tv = FakeTV(services='null', enabled='0')
        self.run_switch('stock', tv)
        self.assertEqual((tv.services, tv.enabled), ('null', '0'))

    def test_glass_requires_running_helper_and_keeps_other_services(self):
        tv = FakeTV(services=OTHERS)
        self.run_switch('glass', tv)
        self.assertEqual(tv.services, OTHERS + ':' + HELPER)
        self.assertEqual(tv.foreground, 'com.gathin.tvhome/.MainActivity')
        self.assertIn('dumpsys accessibility', tv.calls)

    def test_disabled_global_accessibility_is_enabled_for_glass(self):
        tv = FakeTV(services='null', enabled='0')
        self.run_switch('glass', tv)
        self.assertEqual((tv.services, tv.enabled), (HELPER, '1'))

    def test_enabled_list_without_binding_is_failure_and_restores_state(self):
        tv = FakeTV(services=OTHERS, enabled='0')
        tv.bound = False
        with self.assertRaisesRegex(RuntimeError, '已恢复原辅助服务配置'):
            self.run_switch('glass', tv)
        self.assertEqual((tv.services, tv.enabled), (OTHERS, '0'))

    def test_failed_glass_start_restores_existing_helper(self):
        tv = FakeTV()
        tv.fail_start = True
        with self.assertRaisesRegex(RuntimeError, '已恢复原辅助服务配置'):
            self.run_switch('glass', tv)
        self.assertEqual(tv.services, OTHERS + ':' + HELPER)

    def test_failed_stock_start_restores_existing_helper(self):
        tv = FakeTV()
        tv.fail_start = True
        with self.assertRaises(RuntimeError): self.run_switch('stock', tv)
        self.assertEqual(tv.services, OTHERS + ':' + HELPER)

    def test_failed_second_service_write_restores_existing_helper(self):
        tv = FakeTV()
        tv.fail_service_write = 2
        with self.assertRaisesRegex(RuntimeError, '已恢复原辅助服务配置'):
            self.run_switch('glass', tv)
        self.assertEqual(tv.services, OTHERS + ':' + HELPER)

    def test_failed_rollback_reports_incomplete_recovery(self):
        tv = FakeTV()
        tv.fail_start = True
        tv.fail_service_write = 2
        with self.assertRaisesRegex(RuntimeError, '配置恢复未完成'):
            self.run_switch('stock', tv)
        self.assertEqual(tv.services, OTHERS)

    def test_concurrent_service_change_is_not_overwritten_on_failure(self):
        tv = FakeTV()
        tv.fail_start = tv.concurrent_change = True
        with self.assertRaisesRegex(RuntimeError, '未覆盖'):
            self.run_switch('stock', tv)
        self.assertEqual(tv.services, OTHERS + ':new.service/C')

    def test_global_write_that_does_not_take_effect_fails(self):
        tv = FakeTV(services=OTHERS, enabled='0')
        tv.ignore_global = True
        with self.assertRaises(RuntimeError): self.run_switch('glass', tv)
        self.assertEqual((tv.services, tv.enabled), (OTHERS, '0'))

    def test_wrong_device_or_home_aborts_without_mutation(self):
        for attr, value in [('model', 'another-tv'), ('home', 'org.example.stock/.MainActivityExtra')]:
            with self.subTest(attr=attr):
                tv = FakeTV()
                setattr(tv, attr, value)
                with self.assertRaises(RuntimeError): self.run_switch('stock', tv)
                self.assertFalse(any(cmd.startswith(('settings put', 'settings delete', 'am start')) for cmd in tv.calls))

    def test_missing_glass_app_aborts_before_writing(self):
        tv = FakeTV()
        tv.package_present = False
        with self.assertRaises(RuntimeError): self.run_switch('glass', tv)
        self.assertFalse(any(cmd.startswith(('settings put', 'settings delete', 'am start')) for cmd in tv.calls))

    def test_cli_needs_an_explicit_ipv4_address_before_touching_the_tv(self):
        for argv in (['stock'], ['stock', '--host', '192.0.2.0/24'], ['glass', '--host', 'tv.local']):
            with self.subTest(argv=argv), patch.dict(switch.os.environ, {}, clear=True), \
                    patch('sys.argv', ['switch-desktop.py'] + argv), \
                    patch.object(switch.deploy, 'ProjectTV') as tv, patch('sys.stderr'), self.assertRaises(SystemExit):
                switch.main()
            tv.assert_not_called()

    def test_full_helper_name_and_blank_separators_are_preserved(self):
        full = 'com.gathin.tvhome/com.gathin.tvhome.HomeKeyService'
        self.assertEqual(switch.helper_list(OTHERS + ':' + full, False), OTHERS)
        self.assertEqual(switch.helper_list(OTHERS + ':' + full, True), OTHERS + ':' + HELPER)


if __name__ == '__main__':
    unittest.main()

"""Local credential tests: no real ADB, television, or project PIN access."""
import base64
import importlib.util
import json
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location('schedule_pin', Path(__file__).resolve().parents[1] / 'tools/tv-schedule-pin.py')
pin = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(pin)


class SchedulePinTests(unittest.TestCase):
    def test_credential_payload_contains_only_salted_verifier(self):
        credential = pin.credential()
        self.assertRegex(credential['pin'], r'^[0-9]{6}$')
        commands = []
        def tv(command):
            commands.append(command)
            return 'Result: Bundle[{enabled=false}]'
        pin.provision(tv, credential)
        payload = json.loads(base64.b64decode(commands[0].split()[-1]))
        self.assertEqual(set(payload), {'salt', 'digest'})
        self.assertEqual(payload['digest'], credential['digest'])

    def test_private_file_cannot_be_overwritten_and_is_owner_only(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'private/pin.json'
            pin.write_private(path, {'example': True})
            self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)
            self.assertEqual(stat.S_IMODE(path.parent.stat().st_mode), 0o700)
            with self.assertRaises(FileExistsError): pin.write_private(path, {})
            self.assertEqual(json.loads(path.read_text()), {'example': True})

    def test_tampered_credentials_are_rejected_before_transport(self):
        credential = pin.credential()
        credential['digest'] = '00' * 32
        with self.assertRaises(ValueError): pin.verifier(credential)

    def test_failed_reset_retains_old_and_pending_credentials(self):
        with tempfile.TemporaryDirectory() as directory:
            folder = Path(directory)
            old = pin.credential(); pin.write_private(folder / 'pin.json', old)
            def offline(command): raise RuntimeError('offline')
            with self.assertRaises(RuntimeError): pin.reset(offline, folder)
            self.assertEqual(json.loads((folder / 'pin.json').read_text()), old)
            pending = list(folder.glob('pending-pin-*.json'))
            self.assertEqual(len(pending), 1)
            self.assertIsNotNone(pin.verifier(json.loads(pending[0].read_text())))

    def test_successful_reset_preserves_previous_and_replaces_current(self):
        with tempfile.TemporaryDirectory() as directory:
            folder = Path(directory)
            old = pin.credential(); pin.write_private(folder / 'pin.json', old)
            pin.reset(lambda command: 'Result: Bundle[{}]', folder)
            current = json.loads((folder / 'pin.json').read_text())
            self.assertNotEqual(current['salt'], old['salt'])
            previous = list(folder.glob('previous-pin-*.json'))
            self.assertEqual(len(previous), 1)
            self.assertEqual(json.loads(previous[0].read_text()), old)
            self.assertEqual(list(folder.glob('pending-pin-*.json')), [])

    def test_provider_errors_do_not_count_as_success(self):
        rejected = ('Error while accessing provider:com.gathin.tvhome.viewing\n'
                    'java.lang.IllegalArgumentException: 校验信息格式错误\n\tat com.gathin.tvhome.ViewingProvider.call')
        for result in ('', 'Error: no provider', rejected):
            with self.subTest(result=result), self.assertRaises(RuntimeError):
                pin.provision(lambda command: result, pin.credential())
        with self.assertRaisesRegex(RuntimeError, '校验信息格式错误'):
            pin.provision(lambda command: rejected, pin.credential())

    def test_error_text_inside_a_successful_result_is_not_a_failure(self):
        accepted = 'Result: Bundle[{guard_recent_windows=[1 org.example/org.example.ErrorActivity], enabled=true}]'
        pin.provision(lambda command: accepted, pin.credential())

    def test_reset_does_not_reuse_the_old_pin(self):
        with tempfile.TemporaryDirectory() as directory:
            folder = Path(directory)
            old, new = pin.credential(), pin.credential()
            while new['pin'] == old['pin']: new = pin.credential()
            pin.write_private(folder / 'pin.json', old)
            with patch.object(pin, 'credential', side_effect=[old, new]):
                pin.reset(lambda command: 'Result: Bundle[{}]', folder)
            self.assertEqual(json.loads((folder / 'pin.json').read_text()), new)


class PolicyValidationTests(unittest.TestCase):
    def policy(self):
        return {'version': 2, 'enabled': True, 'days': [
            {'controlled': '18:00-21:00', 'outside': 'deny', 'mode': 'quota',
             'windows': '', 'quotaMinutes': 60} for _ in range(7)]}

    def test_all_rule_versions_pass_unchanged_for_the_tv_to_validate(self):
        legacy = {'enabled': False, 'days': [''] * 7}
        self.assertIs(pin.validate_policy(legacy), legacy)
        self.assertNotIn('version', legacy)
        current = self.policy(); current['version'] = 3
        current['days'][0]['periods'] = [{'range': '18:00-19:00', 'mode': 'quota', 'windows': '', 'quotaMinutes': 15}]
        self.assertIs(pin.validate_policy(current), current)

    def test_rejects_a_file_that_is_not_a_weekly_policy(self):
        for value in ([], {'days': [''] * 7}, {'enabled': 1, 'days': [''] * 7},
                      {'enabled': True, 'days': [''] * 6}, {'enabled': True, 'days': 'x' * 7}):
            with self.subTest(value=value), self.assertRaises(ValueError): pin.validate_policy(value)

    def test_bad_policy_never_contacts_tv(self):
        import sys
        with tempfile.TemporaryDirectory() as directory:
            policy = Path(directory) / 'policy.json'; policy.write_text('{"enabled":true,"days":[]}')
            with patch.object(sys, 'argv', ['tv-schedule-pin.py', 'policy', '--file', str(policy)]), \
                    patch.object(pin.deploy.subprocess, 'run') as run:
                with self.assertRaises(ValueError): pin.main()
                run.assert_not_called()


if __name__ == '__main__':
    unittest.main()

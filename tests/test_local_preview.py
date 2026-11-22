"""Preview isolation checks: no emulator or television is contacted."""
import base64
import hashlib
import importlib.util
import json
from pathlib import Path
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location('local_preview', Path(__file__).resolve().parents[1] / 'tools/local-preview.py')
preview = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(preview)


class PreviewIsolationTests(unittest.TestCase):
    def test_non_emulators_are_rejected_before_any_build_or_install(self):
        for qemu in ('0', '', 'false'):
            with self.subTest(qemu=qemu), patch.object(preview, 'adb', return_value=qemu), \
                    patch.object(preview.subprocess, 'run') as run:
                with self.assertRaises(RuntimeError): preview.refresh()
                run.assert_not_called()

    def test_preview_provisions_only_public_demo_verifier_to_preview_package(self):
        calls = []
        def adb(*args, **kwargs):
            calls.append(args)
            return '1' if args[:2] == ('shell', 'getprop') else 'Result: Bundle[{}]'
        with patch.object(preview, 'adb', side_effect=adb), patch.object(preview.subprocess, 'run'):
            preview.refresh()
        provision = next(args for args in calls if 'provision' in args)
        self.assertIn('content://com.gathin.tvhome.preview.viewing', provision)
        payload = json.loads(base64.b64decode(provision[-1]))
        self.assertEqual(set(payload), {'salt', 'digest'})
        expected = hashlib.pbkdf2_hmac('sha256', b'000000', bytes.fromhex(payload['salt']), 120000).hex()
        self.assertEqual(payload['digest'], expected)
        self.assertTrue(any('com.gathin.tvhome.preview/com.gathin.tvhome.ViewingSettingsActivity' in args for args in calls))

    def test_provider_error_prevents_opening_page(self):
        calls = []
        def adb(*args, **kwargs):
            calls.append(args)
            return '1' if args[:2] == ('shell', 'getprop') else 'Error: no provider'
        with patch.object(preview, 'adb', side_effect=adb), patch.object(preview.subprocess, 'run'):
            with self.assertRaises(RuntimeError): preview.refresh()
        self.assertFalse(any('am' in args for args in calls))


if __name__ == '__main__': unittest.main()

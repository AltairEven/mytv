"""Offline protocol framing checks; never opens a socket."""
import importlib.util
from pathlib import Path
import struct
import unittest

SPEC = importlib.util.spec_from_file_location('tcast_push', Path(__file__).resolve().parents[1] / 'tools/tcast-push.py')
tcast = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(tcast)


def frame(text):
    data = text.encode()
    return struct.pack('>I', len(data)) + data


class FramingTests(unittest.TestCase):
    def test_complete_messages_are_split_and_a_partial_one_is_kept(self):
        partial = frame('223>>PROGRESS>>p>>l>>5>>x')
        found, rest = tcast.messages(frame('150>>YES') + partial[:7])
        self.assertEqual((found, rest), (['150>>YES'], partial[:7]))

    def test_a_length_that_was_negative_or_huge_fails_instead_of_looping(self):
        for header in (struct.pack('>i', -4), struct.pack('>I', tcast.MAX_MESSAGE + 1)):
            with self.subTest(header=header), self.assertRaises(ConnectionError):
                tcast.messages(header + b'data')


if __name__ == '__main__':
    unittest.main()

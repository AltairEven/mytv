#!/usr/bin/env python3
"""Project-only PIN management. Never print or transmit the plaintext PIN to the television."""
import argparse
import base64
from datetime import datetime
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import secrets
import shlex

# Shares the TV client, device profile and provider checks with the deployment tool.
_SPEC = importlib.util.spec_from_file_location('tv_deploy', Path(__file__).with_name('tv-deploy.py'))
deploy = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(deploy)

WORKSPACE = Path(__file__).resolve().parents[2]
PRIVATE = WORKSPACE / 'private'
PIN_FILE = PRIVATE / 'pin.json'
ITERATIONS = 120000


def credential():
    pin = str(secrets.randbelow(1000000)).zfill(6)
    salt = secrets.token_hex(16)
    digest = hashlib.pbkdf2_hmac('sha256', pin.encode('ascii'), bytes.fromhex(salt), ITERATIONS).hex()
    return {'pin': pin, 'salt': salt, 'digest': digest, 'iterations': ITERATIONS}


def write_private(path, value):
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    with open(path, 'x', opener=lambda name, flags: os.open(name, flags, 0o600)) as stream:
        json.dump(value, stream, ensure_ascii=False, indent=2)
        stream.write('\n')
        stream.flush()
        os.fsync(stream.fileno())


def verifier(value):
    pin, salt, digest = value['pin'], value['salt'], value['digest']
    if len(pin) != 6 or not pin.isascii() or not pin.isdigit() or value['iterations'] != ITERATIONS:
        raise ValueError('Invalid project credential')
    if len(bytes.fromhex(salt)) != 16 or len(bytes.fromhex(digest)) != 32:
        raise ValueError('Invalid project verifier')
    expected = hashlib.pbkdf2_hmac('sha256', pin.encode('ascii'), bytes.fromhex(salt), ITERATIONS).hex()
    if not secrets.compare_digest(expected, digest):
        raise ValueError('Project credential failed verification')
    return {'salt': salt, 'digest': digest}


def payload(value):
    return base64.b64encode(json.dumps(value, separators=(',', ':')).encode()).decode('ascii')


def provision(tv, value):
    # The raw PIN must never appear in a shell command, APK, provider or terminal output.
    encoded = payload(verifier(value))
    deploy.provider_result(tv('content call --uri content://com.gathin.tvhome.viewing --method provision --arg '
                              + shlex.quote(encoded)))


def reset(tv, directory=PRIVATE):
    current = directory / 'pin.json'
    pending = directory / ('pending-pin-' + datetime.now().strftime('%Y%m%d-%H%M%S-%f') + '.json')
    previous = json.loads(current.read_text()) if current.exists() else None
    value = credential()
    while previous is not None and value['pin'] == previous['pin']:
        value = credential()
    write_private(pending, value)
    # If transport fails, keep both old and pending credentials; never lose the new PIN after a partial write.
    provision(tv, value)
    if previous is not None:
        write_private(directory / ('previous-pin-' + datetime.now().strftime('%Y%m%d-%H%M%S-%f') + '.json'),
                      previous)
    os.replace(pending, current)
    return current


def validate_policy(value):
    """Envelope only: the TV parses every rule and keeps the old policy when it rejects one."""
    if (not isinstance(value, dict) or type(value.get('enabled')) is not bool
            or not isinstance(value.get('days'), list) or len(value['days']) != 7):
        raise ValueError('Expected {"enabled": true|false, "days": [seven entries]}')
    return value


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['init', 'provision', 'reset', 'status', 'policy'])
    parser.add_argument('--host', default=os.environ.get('TV_HOST'))
    parser.add_argument('--port', type=int, default=5555)
    parser.add_argument('--profile', type=Path, default=WORKSPACE / 'tv-device.json')
    parser.add_argument('--file', type=Path, help='JSON policy file: v1 time ranges, v2 daily rules or v3 independent periods')
    args = parser.parse_args()
    if args.action == 'init':
        write_private(PIN_FILE, credential())
        print('PIN created locally. Read privately:', PIN_FILE)
        return
    value = None
    if args.action == 'policy':
        if args.file is None: parser.error('policy requires --file')
        value = validate_policy(json.loads(args.file.read_text()))
    if not args.host:
        parser.error('Set --host or TV_HOST; no default device address is stored in this repository')
    try:
        deploy.check_target(args.host, args.port)
        profile = deploy.load_profile(args.profile)
    except (OSError, RuntimeError, ValueError) as error:
        parser.error(str(error))
    tv = deploy.ProjectTV(args.host, args.port)
    deploy.check_identity(tv, profile)
    if args.action == 'provision':
        provision(tv, json.loads(PIN_FILE.read_text()))
        print('PIN verifier provisioned. Plaintext remains only in:', PIN_FILE)
    elif args.action == 'reset':
        print('PIN reset. Read the new PIN privately:', reset(tv))
    elif args.action == 'status':
        print(deploy.provider_result(tv(deploy.STATUS)))
    elif args.action == 'policy':
        deploy.provider_result(tv('content call --uri content://com.gathin.tvhome.viewing --method policy --arg '
                                  + shlex.quote(payload(value))))
        print('Policy applied.')


if __name__ == '__main__':
    main()

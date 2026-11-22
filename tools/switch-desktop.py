#!/usr/bin/env python3
"""Switch this TV between stock and glass without changing its default HOME."""
import argparse
from datetime import datetime
import importlib.util
import json
import os
from pathlib import Path
import re
import shlex
import time

# Same TV client, address check and device profile as the deployment tool.
_SPEC = importlib.util.spec_from_file_location('tv_deploy', Path(__file__).with_name('tv-deploy.py'))
deploy = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(deploy)
HELPERS = {'com.gathin.tvhome/.HomeKeyService',
           'com.gathin.tvhome/com.gathin.tvhome.HomeKeyService'}


def helper_list(current, enable):
    parts = [] if current in ('', 'null') else current.split(':')
    parts = [part for part in parts if part not in HELPERS]
    if enable:
        parts.append('com.gathin.tvhome/.HomeKeyService')
    return ':'.join(parts)


def switch_to(desktop, tv, backup_root, profile, pause=time.sleep):
    if desktop not in ('stock', 'glass'):
        raise ValueError('未知桌面')
    deploy.check_identity(tv, profile)
    current = tv('settings get secure enabled_accessibility_services')
    enabled = tv('settings get secure accessibility_enabled')
    home = tv('cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME')
    if home.splitlines()[-1:] != [profile['stock_home']]:
        raise RuntimeError('默认 HOME 与记录不符，已停止，未修改电视。')
    if desktop == 'glass' and not tv('pm path com.gathin.tvhome').startswith('package:'):
        raise RuntimeError('未找到玻璃应用，已停止，未修改电视。')
    backup = backup_root / (datetime.now().strftime('%Y%m%d-%H%M%S-%f') + '-' + desktop)
    backup.mkdir(parents=True, mode=0o700)
    state = backup / 'state.json'
    with open(state, 'x', opener=lambda path, flags: os.open(path, flags, 0o600)) as stream:
        json.dump({'enabled_accessibility_services': current,
                   'accessibility_enabled': enabled, 'home': home}, stream,
                  ensure_ascii=False, indent=2)
        stream.write('\n')

    applied_services = None
    attempted_services = {current}
    changed_enabled = False

    def write_services(value):
        nonlocal applied_services
        applied_services = value
        attempted_services.add(value)
        tv('settings put secure enabled_accessibility_services ' + shlex.quote(value))

    try:
        without = helper_list(current, False)
        if current not in ('', 'null') and without != current:
            write_services(without)
            pause(1)
        component = profile['stock_home'] if desktop == 'stock' else 'com.gathin.tvhome/.MainActivity'
        output = tv('am start -a android.intent.action.MAIN -n ' + component)
        if re.search(r'(?i)error|exception|permission denial', output):
            raise RuntimeError(output)
        wanted = (helper_list(current, True) if desktop == 'glass'
                  else without if applied_services is not None else current)
        if desktop == 'glass':
            write_services(wanted)
            changed_enabled = enabled != '1'
            tv('settings put secure accessibility_enabled 1')
        if tv('settings get secure enabled_accessibility_services') != wanted:
            raise RuntimeError('辅助服务名单写入未生效。')
        if desktop == 'glass' and tv('settings get secure accessibility_enabled') != '1':
            raise RuntimeError('无障碍服务总开关未生效。')
        for attempt in range(8):
            foreground = deploy.foreground(tv('dumpsys activity activities'), component)
            bound = desktop == 'stock' or 'Service[label=Home button,' in tv('dumpsys accessibility')
            if foreground and bound:
                break
            if attempt == 7:
                raise RuntimeError('目标页面或 HOME 辅助服务没有就绪，未判定切换成功。')
            pause(1)
    except Exception as error:
        recovery = '未改动辅助服务配置'
        try:
            if applied_services is not None:
                actual = tv('settings get secure enabled_accessibility_services')
                if actual not in attempted_services:
                    recovery = '检测到服务名单另有变化，未覆盖；请查看本次备份'
                else:
                    command = ('settings delete secure enabled_accessibility_services' if current == 'null'
                               else 'settings put secure enabled_accessibility_services ' + shlex.quote(current))
                    tv(command)
                    if tv('settings get secure enabled_accessibility_services') != current:
                        raise RuntimeError('原辅助服务名单未恢复')
                    if changed_enabled and tv('settings get secure accessibility_enabled') == '1':
                        tv('settings delete secure accessibility_enabled' if enabled == 'null'
                           else 'settings put secure accessibility_enabled ' + shlex.quote(enabled))
                        if tv('settings get secure accessibility_enabled') != enabled:
                            raise RuntimeError('原无障碍总开关未恢复')
                    recovery = '已恢复原辅助服务配置'
        except Exception as recovery_error:
            recovery = '配置恢复未完成：' + str(recovery_error)
        raise RuntimeError('切换失败；' + recovery + '。备份：' + str(backup)) from error
    return backup


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('desktop', choices=['stock', 'glass'])
    parser.add_argument('--host', default=os.environ.get('TV_HOST'), help='电视当前 IPv4；没有默认地址')
    parser.add_argument('--port', type=int, default=5555)
    parser.add_argument('--profile', type=Path, default=deploy.ROOT.parent / 'tv-device.json')
    args = parser.parse_args()
    try:
        deploy.check_target(args.host, args.port)
        profile = deploy.load_profile(args.profile)
    except (OSError, RuntimeError, ValueError) as error:
        parser.error(str(error))
    switch_to(args.desktop, deploy.ProjectTV(args.host, args.port), deploy.WORK / 'desktop-switch', profile)
    print('已核对进入' + ('原始桌面，并暂停玻璃守护。' if args.desktop == 'stock'
                      else '玻璃桌面，HOME／IPTV 返回守护已运行。'))


if __name__ == '__main__':
    main()

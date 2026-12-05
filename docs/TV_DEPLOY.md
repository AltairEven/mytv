# 电视安装与配置核验

今后统一运行 `tools/tv-deploy.py`，不再拼接临时 ADB 命令或运行历史阶段安装脚本。它调用既有上游 Python ADB 客户端和已审阅的多屏互动工具，不使用普通 pm 安装，也不切换默认 HOME。

## 交互控制台

在 Finder 双击 [tv-deploy.command](../tools/tv-deploy.command)，即可在终端打开菜单；指向它的软链（例如父工作区的 `release/tv-deploy.command`，放在安装包旁边）同样可用。也可以从本仓库根目录运行：

```sh
python3 tools/tv-deploy.py console
```

选 **1** 只读检查，或选 **2** 部署默认版本并核验。输入电视当前显示的 IPv4 地址即可自动选用并核验本机预填的已测试 Release 包。部署弹出提示时，在电视上选择「同意」更新。默认 ADB 端口为 5555。选 **0** 退出。

部署其他已测试版本时，选 **3** 并输入 APK 路径和对应的 SHA-256。默认包来自本地 `tv-device.json` 的 `tested_release`，其中 `apk` 相对于该文件所在目录，`sha256` 应使用与该包测试结果对应的摘要。重新构建导致哈希变化时，部署会在连电视之前停止。终端会显示每次操作的备份和报告目录。

## 开启应用库，用遥控器选择首页应用

1. 确认电视的 ADB 调试已开启，查看电视当前的 IPv4 地址。
2. 在 Mac 上双击 `tv-deploy.command`。如电视仍是 code 23，先选 **2「部署默认版本并核验」** 安装含应用库 PIN 验证的最新版本，在电视上同意更新。已经开启应用库的电视在更新后可直接进行下一步；首次开启则选 **4「开启应用库」**，输入电视地址。重新载入变更后的主题时，曾用遥控器手调的列数、动效、壁纸选择等可能恢复为主题默认值。
3. 在允许观看的时段，按方向键移到首页最后一排之后的「应用库」，按确定，输入现有的 6 位管理 PIN，选择「打开应用库」。在应用上按确定切换勾选，按返回查看首页。每次重新进入应用库都需要验证 PIN。

对应的命令是 `python3 tools/tv-deploy.py enable-library --host <TV_IP>`。工具先核对身份、备份现场和电视上的原始 `config.json`，只把实际主题中的 `app_library` 和 `app_library_selection` 设为 `true`。写入前会比对原文件与临时文件的哈希，写入后读回整份主题，并核验玻璃桌面在前台、helper 已绑定。通过后才同步本机设备配置中的这两个预期值。

如果写入后核验中断，先查看报告、解决报错，再选 **4**。两个开关已经启用时会跳过写入，重新打开桌面并完成核验。原主题备份位于当次报告的 `before-theme.json`。

## 核验现有配置

在本仓库根目录运行（将 `<TV_IP>` 换成电视当前地址）：

```sh
python3 tools/tv-deploy.py verify --host <TV_IP>
```

`verify` 只读设备状态并拉取已安装 APK 到本机。它检查设备身份、原 HOME 及启用状态、必要应用和停用列表、helper 名单与实际绑定、ADB、自启动 allow、主题和时段配置有效性；不会切画面、创建电视截图或写电视设置。核验成功不代表 PIN 输入、遥控器或媒体播放已经人工验收。

## 安装已测试的正式包

先完成项目要求的构建和测试，并取得该 APK 的 SHA-256；脚本本身不代替开发测试。然后运行：

```sh
python3 tools/tv-deploy.py install --host <TV_IP> \
  --apk launcher/app/build/outputs/apk/release/app-release.apk \
  --sha256 <已测试APK的SHA256>
```

流程依次为：

1. 在本机固定候选包内容，核对哈希、大小、包名、Release 标志、SDK、不注册 HOME、不带 INTERNET 权限及设置页不导出。
2. 核对指定电视的身份，独立备份当前 APK、包和设置快照、主题、规则、用量、原 HOME、辅助服务及自启动状态。任何备份或前置核验失败都会停止。
3. 相同 APK 已安装时跳过更新，也不切画面。不同 APK 必须增加 versionCode；拒绝降级、同版本不同内容、SDK 不兼容或签名证书不一致。
4. 只向指定电视临时提供这一份 APK，调用本仓库的多屏互动工具 `tools/tcast-push.py`。需要在电视上同意更新。拒绝、失败或超时不自动重试；成功、异常或中断后均关闭临时 HTTP 服务。
5. 打开玻璃界面，等待 `MainActivity` 真正进入前台且 helper 已绑定，拉回已安装 APK 核对哈希，并比对安装前后的包、默认 HOME、辅助服务、自启动、主题、规则、用量和 boot ID。PIN 页、时段页或其他应用内页面不能代替桌面通过核验。保存最终截图，只清除本次创建的电视截图临时文件。

脚本不会停用原桌面或安装器、改默认 HOME、授予权限、重置 PIN、清数据、开关管控或重启。若用户为了开 ADB 在电视上临时关闭管控，脚本会保留这个状态；验收后应在电视恢复原开关，或使用已有规则管理脚本明确恢复，不能猜测原状态。

## 本地配置、依赖和报告

默认设备配置为本仓库所在目录（父工作区）的 `tv-device.json`，也可用 `--profile <本地文件>` 指定。它保存设备身份和预期状态，权限 0600，不进入源码仓库，也不保存默认 IP。格式见 [示例](../examples/tv-device.example.json)：

- `identity`：要核对的 `getprop` 属性 → 期望值（字符串）。所有工具在其他命令之前逐项读取，任一不符即停止。用 `adb shell getprop <属性>` 读取自己电视的值填入；固件可用 `ro.build.fingerprint`，或厂商自己的版本属性（例如 TCL 的 `ro.software.version_id`）。属性名只允许字母、数字、`_`、`.`、`-`。
- `stock_home`、`required_packages`、`expected_disabled`、`theme`：原 HOME 组件、必须启用的包、应停用的包和主题预期值；有意修改后需同步更新。
- 可选 `tested_release`：`{"apk": <相对配置文件的路径>, "sha256": ...}`，控制台「部署默认版本」使用。

ADB 连接使用子模块的 `upstream/tools/tv.py` 与 `upstream/tools/adbkey/` 密钥，Python 为父工作区的 `.venv/bin/python`（装有上游 `tools/requirements.txt`）。安装包检查使用本机已有 Android SDK 的 `apkanalyzer`、Build Tools 34.0.0 的 `apksigner` 和 JDK 17；支持已有 `ANDROID_HOME`、`JAVA_HOME`，否则使用当前 Mac 已配置的 Homebrew 路径。不安装新依赖。

`--host` 或 `TV_HOST` 必须明确提供单个 IPv4 地址；可用 `--port` 指定已知 ADB 端口。连接失败先检查 IP、ADB 和授权，不扫描网络。当前脚本的 HTTP 推送按直连电视设计，不自动套用 ADB relay 地址。

每次运行在父工作区的 `work/deploy/<UTC+8时间戳-随机后缀>/` 创建独立目录（0700），报告和设备数据文件为 0600。包括目标参数 `request.json`、当次预期值 `profile.json`、`before-state.json`、`before.apk`、各阶段 `*-checks.json`、`result.json`；安装还包含固定的 `candidate.apk`、`artifact.json`，推送后有下载/服务关闭记录 `transfer.json`，成功后有 `after-state.json`、`after.apk`、`glass.png`。终端仅显示目录、结果与失败项，完整设备信息留在本机。

退出码 0 表示自动核验通过或相同包已安装；退出码 1 表示执行/核验失败，2 表示命令参数错误。失败后先查看报告；若安装结果不明确，运行 `verify` 读取现状，不要反复推送或用直接 pm 命令兜底。不会自动回滚 APK 或全量设置快照。

用量允许在正常观看中增长，同一电视日期内减少会失败；跨午夜时明确标为未核验，不据此声称累计账本连续性已验证。配置快照与 APK 备份不是整机镜像、私有应用数据或 PIN 的完整备份。原 PIN、实体 HOME/返回/退格及 HDMI 音画仍按本次改动范围人工确认。

## 开发验证

```sh
python3 -m unittest discover -s tests -v
```

测试只用模拟电视、模拟网络和临时目录。实现时另用已保存的实机输出做了离线重放，并检查真实候选 APK 的 manifest 与签名；这些都不连接电视，不替代新脚本首次实际安装验收。

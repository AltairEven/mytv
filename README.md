# Glass TV：双入口电视界面与每日管控

基于 [Gathin23/cleanyourtv](https://github.com/Gathin23/cleanyourtv) 的 launcher 定制。上游以 git 子模块 `upstream/` 引入并固定在某个提交，本仓库从不修改其中文件：构建时复制上游源码，应用 [`launcher/upstream.patch`](launcher/upstream.patch)，再叠加本仓库自己的源码和资源。保留上游 MIT 与字体许可证（字体许可证见 `upstream/launcher/FONT-LICENSE-OFL.txt`）。当前上游为 3.6（`f63a1eb`），源码版本 **2.15-upstream3.6 / code 26**。实际设备安装与验收状态以父工作区的 `CURRENT_STATE.md` 为准。

普通应用界面，不声明 HOME、不替换系统默认桌面、不增加 INTERNET 权限或运行库依赖。提供爱奇艺、HDMI 两个入口，以及 PIN 保护的每周管控设置。默认配置（`config_glass.xml`）适配一台 TCL 电视的 HDMI1，其他型号需要改配置并实机验证。

## 项目目录

| 目录 | 内容 |
| --- | --- |
| [`upstream/`](upstream/) | 上游 cleanyourtv 子模块，只读 |
| [`launcher/`](launcher/) | Gradle 构建入口；`app/src/` 是本仓库新增的代码、资源和测试，`upstream.patch` 是对上游 11 个文件的改动 |
| [`themes/glass/`](themes/glass/) | 双入口玻璃主题的配置与壁纸 |
| [`tools/`](tools/) | 安装核验、切换桌面、本机预览、PIN 与规则管理、上游补丁维护 |
| [`examples/`](examples/) | 每周管控规则和本地设备配置示例 |

## 工作区布局

本仓库只放源码。工具把本机数据放在**仓库的上一级目录**，所以要把仓库克隆进一个专用的工作区目录（例如 `~/TV/glass-tv`），不要直接放在主目录或其他项目旁边，否则报告和检出会写进无关的目录。

| 上一级目录中的路径 | 内容 | 来源 |
| --- | --- | --- |
| `tv-device.json` | 这台电视的身份与预期配置（0600） | 照 [示例](examples/tv-device.example.json) 手工填写，见 [说明](docs/TV_DEPLOY.md#本地配置依赖和报告) |
| `private/pin.json` | 管理 PIN | `tools/tv-schedule-pin.py init` |
| `.venv/` | 运行上游 `tv.py` 的 Python 环境 | `python3 -m venv ../.venv && ../.venv/bin/python -m pip install -r upstream/tools/requirements.txt` |
| `work/` | 部署报告与安装前备份、切桌面备份、补丁检出、临时截图 | 工具自动创建；内容都是临时的，任务结束后清空 |
| `release/` | 留存的安装包，`tv-device.json` 的 `tested_release` 指向它 | 构建后手工复制，只留最新一个 |

本机预览的模拟器环境在同一目录的 `.android/preview-*`，见 [本机预览](docs/LOCAL_PREVIEW.md)。

## 管控行为

- 每天设置多个管控范围；范围外可选完全可用或完全不可用。
- 范围内可选指定可用时间段，或当天共享的累计额度。
- 每日设置里的「各时段限制策略」支持为每段或其中一部分设置独立的可用窗口或累计额度。未单独设置的范围沿用当天默认规则。独立额度按日期与本段开始时间记账，新增额度从本段首次使用开始累计，原每日账本保留。跨夜范围在两个自然日分别设置策略。
- 额度模式按“亮屏且玻璃应用不在前台”累计，包含原桌面和外部系统设置；玻璃内 PIN/时段设置及待机暂停。Activity 切换有 200 ms 防抖。
- 在「时段」验证管理 PIN 后，可选择「一次性授权」。输入 1～300 之间任意整数分钟，也可按左右键逐分钟调整。确认后桌面显示剩余时间。期间优先放行并暂停扣减每日额度，可以在同一入口重新授权或提前结束。有未保存的每周规则时，授权操作完成后返回规则编辑页保留草稿。
- 一次性授权依赖已绑定的观看守护服务。电视待机、关机或守护服务停止时，授权失效。到期或提前结束时按当前常规规则重新判定，允许时继续播放，禁止时返回玻璃桌面并请求暂停。
- 到点或额度耗尽时返回玻璃，请求媒体暂停及音频焦点，并将入口置灰。进入可用时段只恢复入口。桌面左侧玻璃卡显示当前状态和下一次开放时间或剩余可看时长，仍可观看且不足 10 分钟时显示琥珀棕。
- 亮屏使用外部应用时，有效的一次性授权优先显示授权剩余时间，进入或离开固定管控时段都连续计时。返回玻璃桌面即隐藏浮层，授权继续计时；再次打开应用会显示当时的余量。授权到期或提前结束后，按每周规则决定是否继续显示。常规管控时段内按当前额度或可用窗口倒计时，管控外隐藏。如果整周全天可用且没有观看上限，则显示当天剩余时间。浮层位于左上角，平时以 35% 不透明度按分钟更新，最后 60 秒完全不透明、按秒更新。
- 自然日分账、不结转；修改规则不会清零已用量。私有账本使用单调时钟计算、定期保存。突然断电可能丢失未落盘尾段，现有辅助服务启动前仍有空窗。
- 旧时段格式等效迁移。PIN 明文不在 APK 中；电视仅保存盐与校验值。

[规则示例](examples/policy.json) 默认关闭。玻璃主题保留已部署的双入口、效果与壁纸，实机应用隐藏清单仍保存在父工作区设备配置的 `theme` 字段。构建只生成 APK，主题由电视上的应用单独读取。

## 本机原生页面预览

可在 Mac 的 Android TV 模拟器中直接运行 PIN／时段页面：`python3 tools/local-preview.py start`。修改后用 `refresh` 重新构建查看，演示 PIN 为 `000000`。预览使用独立 Debug 包名，不读取真实电视 PIN。[操作说明](docs/LOCAL_PREVIEW.md)。

## 本地构建与测试

需要 JDK 17、Android SDK Platform/Build Tools 34；Gradle wrapper 为 8.9。首次检出后先取子模块。本机从源码仓库根目录执行以下命令，`env.sh` 会指向工作区保留的签名环境。清理缓存后首次构建会重新下载 Gradle 和依赖。

```sh
git submodule update --init
source ../env.sh
cd launcher
./gradlew test lintRelease assembleRelease
```

在仓库根目录运行管理工具单元测试（模拟传输，不连接电视）：

```sh
python3 -m unittest discover -s tests -v
```

发布包应小于 524288 字节。构建不会安装应用。不要运行上游的 `build-and-install.sh`，它会安装并改默认 HOME。

## 上游同步与补丁

上游文件补丁先应用到 `launcher/app/build/upstream-src/`（`patchUpstream` 任务，在每次构建前自动运行）；补丁对不上时构建直接失败，不会悄悄用未修改的上游文件。本仓库新增的 Java 类、资源和测试直接放 `launcher/app/src/`，新文案放 `strings_glass.xml`；与上游同名的文件会导致重复类或重复资源错误。

修改被补丁覆盖的上游文件，或升级上游：

```sh
git -C upstream fetch && git -C upstream checkout <新提交>   # 仅升级时
tools/upstream-patch.sh edit   # 在父工作区 ../work/upstream-edit 生成上游+补丁的检出，升级冲突会留下冲突标记
# 在 ../work/upstream-edit/launcher/app/src 里修改或解决冲突
tools/upstream-patch.sh save   # 写回 launcher/upstream.patch，并移除该检出
```

之后照常构建和测试，再一起提交子模块指针与补丁。升级时留意上游新配置项的默认值：本仓库在 `config.xml` 补丁里固定了 `home_long_press_home=true`（每次按 HOME 都直达玻璃，不先显示原桌面）和 `tile_menu=false`（长按确认键仍直接打开应用信息）。HomeKeyService 只加挂钩：电视自带播放页按返回回到玻璃、托管 ViewingGuard（因此始终订阅窗口切换事件）、按组件启动玻璃；遥控器设置键和 ALL_APPS 留给电视原生处理。与具体电视绑定的值集中在 `launcher/app/src/main/res/values/config_glass.xml`：流媒体应用包名、电视自带播放页组件与信源号、按返回回玻璃的窗口、管控永不限制的系统包；换电视时改这个文件。

## 电视安装与配置核验

`python3 tools/switch-desktop.py stock|glass --host <TV_IP>` 在原桌面与玻璃之间切换：只增删本应用的辅助服务，不改默认 HOME，当次备份写入父工作区的 `work/desktop-switch/`。

运行 `python3 tools/tv-deploy.py console` 打开部署控制台，选择只读检查或部署并核验，再输入电视当前 IP。直接使用 `verify`、`install` 子命令时，指定 `--host`，安装还须提供已测试的 `--apk` 和 `--sha256`。备份和报告写入父工作区的 `work/deploy/`。[安装与核验说明](docs/TV_DEPLOY.md)。

## 项目 PIN 管理工具

连接电视的工具运行子模块里的上游 `tools/tv.py`。它使用 `upstream/tools/adbkey/` 里的 ADB 密钥（被上游 `.gitignore` 忽略，缺失时退回 `~/.android/adbkey`），Python 用父工作区的 `.venv`（见上文「工作区布局」）。

本机 PIN 保存在父工作区的 `private/pin.json`。`init` 仅首次初始化，已有文件时拒绝覆盖；`reset` 保留旧凭据与失败时的待确认凭据。不要把 PIN 发到聊天、日志或提交中。

设备地址必须通过 `--host` 或 `TV_HOST` 显式提供（单个 IPv4，端口默认 5555，可用 `--port` 改）；本仓库不保存真实地址。设备身份读取父工作区 `tv-device.json`（[格式](docs/TV_DEPLOY.md#本地配置依赖和报告)），与 `tools/tv-deploy.py` 共用同一 ADB 客户端和身份核对。

```sh
python3 tools/tv-schedule-pin.py status --host <TV_IP>
python3 tools/tv-schedule-pin.py reset --host <TV_IP>
```

`policy --file <JSON> --host <TV_IP>` 本地只核对文件外形（`enabled` 布尔值与 7 天条目），规则细节由电视端校验；电视拒绝时保留原规则，并显示电视给出的原因。v1/v2 文件继续适用。从 code 21 起，支持在 v3 每日对象中加 `periods`，每条包含 `range`、`mode`、`windows`、`quotaMinutes`。日字段继续定义默认策略和总管控范围。独立策略不得重叠，且必须包含在对应自然日的管控范围内。任何写操作前都会核对 `tv-device.json` 里 `identity` 列出的设备属性。

## 验证与限制

Java 单测覆盖应用库 PIN、观看规则、授权及倒计时刷新。维护工具使用模拟电视测试。倒计时采用系统无障碍浮层，视频、HDMI 信源上的可见性和实体遥控器操作需在目标电视上核验。

本仓库只放源码。设备配置 `tv-device.json`、凭据 `private/`、最新安装包 `release/`、临时目录 `work/` 和环境 `.venv/` 都在本仓库所在的父工作区，不进入仓库；`work/` 在任务结束后清空。

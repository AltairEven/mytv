# 在 Mac 上调试原生 PIN／时段页面

这是运行真实 Android 页面代码的本地电视模拟器，适合修改布局、焦点、方向键导航、输入反馈及时间选择器。APK 包名为 `com.gathin.tvhome.preview`，与正式 `com.gathin.tvhome` 隔离。使用公开演示 PIN **000000**，不读取或复制家庭电视的项目 PIN。

## 使用

在仓库根目录运行：

```sh
python3 tools/local-preview.py start
```

它只启动工作区内的本地模拟器，构建并安装 Debug 版，直接打开原生管理验证页面。输入演示 PIN 后可编辑和保存模拟器内的规则。首次启动和构建需要稍等。

修改 `ViewingSettingsActivity.java` 或 `RemoteTimeDialog.java` 后：

```sh
python3 tools/local-preview.py refresh
```

方向键移动，回车/确认选择，返回可使用模拟器侧栏 Back。也可使用命令行发送方向键：

```sh
python3 tools/local-preview.py key DOWN
python3 tools/local-preview.py key CENTER
python3 tools/local-preview.py key BACK
python3 tools/local-preview.py stop
```

`refresh` 会重新打开 PIN 页，保留模拟器中已保存的规则；取消的草稿不保存。演示校验值会重新初始化，真实电视的 PIN 和规则不受影响。

## 重建本机预览环境

预览环境可按需重建。清理过 `.android/preview-*` 后，在父工作区根目录执行以下命令。SDK 和系统镜像需要重新下载，文件保存在工作区内。

```sh
source ./env.sh
preview_sdk="$PWD/.android/preview-sdk"
mkdir -p "$preview_sdk" .android/preview-user .android/preview-avd
(
  export ANDROID_USER_HOME="$PWD/.android/preview-user"
  export ANDROID_EMULATOR_HOME="$ANDROID_USER_HOME"
  export ANDROID_AVD_HOME="$PWD/.android/preview-avd"
  sdkmanager --sdk_root="$preview_sdk" --licenses &&
  sdkmanager --sdk_root="$preview_sdk" 'platform-tools' 'emulator' 'system-images;android-34;android-tv;arm64-v8a' &&
  AVDMANAGER_OPTS="-Dcom.android.sdkmanager.toolsdir='$preview_sdk/cmdline-tools/latest'" \
    avdmanager create avd --name GlassTV_UI_API34 \
    --package 'system-images;android-34;android-tv;arm64-v8a' --device tv_1080p &&
  sed -i '' 's/^hw.keyboard=no$/hw.keyboard=yes/' "$ANDROID_AVD_HOME/GlassTV_UI_API34.avd/config.ini"
)
```

创建完成后在 `glass-tv/` 运行 `python3 tools/local-preview.py start`。脚本使用另一个本机 ADB 端口 5038 和固定设备 `emulator-5560`，写入前核对 `ro.kernel.qemu=1` 并设置显示为 1920×1080、240 dpi。构建复用 `env.sh` 指向的 JDK、构建 SDK 和工作区签名密钥。

## 隔离与验证范围

只有 Debug 构建添加 `.preview` 后缀，并通过 Debug manifest 导出设置页面用于本地入口。Release 仍保持设置页不导出、原包名和原 PIN 验证。没有增加运行库依赖、HOME 注册或 INTERNET 权限。

本地可以确认布局、焦点、错误 PIN、锁定反馈、保存/取消及方向键操作。模拟器运行 Android 14，家中电视是 Android 9；系统键盘、原生控件和厂商遥控器行为可能不同。HDMI、停声、HOME 辅助服务、待机和厂商安装策略仍需实机验收。

正式包 PIN 页保留 `FLAG_SECURE`。仅当应用可调试且包名严格等于 `com.gathin.tvhome.preview` 时允许截图，便于本地对比 UI；两项条件缺一即禁止 PIN 页截图。可用 `screenshot <文件.png>` 导出本地演示页面，不应用于真实电视 PIN。

## 本轮界面调整

code 18 / 2.9-ui2 延续蓝绿渐变、玻璃卡片和青色焦点边框。PIN 页只显示一个六位掩码输入框、验证和返回按钮，不提供屏幕数字键盘，也不自动弹出系统软键盘；使用遥控器数字键或键盘输入，退格删除，输满六位后焦点进入“解锁设置”。此时按退格会回到输入框并删除末位，可直接纠错后继续输入。原有错误次数、编辑会话、后台验证和正式包防截图规则保留。

每周页面新增“多天统一设置”：可选工作日、周末、全选/清空，也可逐日增减。选择后以最早选中的一天为编辑起点，编辑一份完整配置，统一应用到所选日期。管控范围、外部策略、内部模式、可用时间段和每日额度一起复制；各天用量仍独立。普通日期卡片也进入同一个编辑流程。

“应用到…”先更新本次每周草稿，点击“保存全部规则”才持久化。取消本次编辑不修改周草稿，离开而不保存不改变已保存配置。窗口范围越界会报错，不会部分应用。跨夜时段延续次日，若修改未选日期的时段，会在应用前列出这些日期供确认；未选日期的模式/外部策略/额度保持原值。

本机截图保存到父工作区的 `work/`，看完即删。本工具只更新模拟器；真实电视的当前部署状态以父工作区 `CURRENT_STATE.md` 为准，正式安装走 [统一脚本](TV_DEPLOY.md)。模拟器若自动休眠，`start`/`refresh` 会先核对本机 qemu 目标并唤醒虚拟显示屏。

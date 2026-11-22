# 文件规范

- `upstream/` 是上游 cleanyourtv 子模块，永不直接修改。对上游文件的改动只通过 `tools/upstream-patch.sh edit|save` 维护在 `launcher/upstream.patch`；新增文件不进补丁。
- `launcher/app/src/main/java/` 保存本仓库新增的应用逻辑，`launcher/app/src/main/res/` 按 Android 约定保存新增布局、Drawable 和文案。资源文件和 ID 使用小写 snake_case，新文案放 `strings_glass.xml`（上游 `strings.xml` 不动），供多个语言或布局变体共用的组件放在单独的布局资源里。
- `themes/glass/` 只存玻璃主题的配置和媒体资源，`tools/` 保存日常维护工具，`docs/` 保存使用说明，`examples/` 保存可公开的示例。设备身份只放父工作区 `tv-device.json`（格式见 `examples/tv-device.example.json`），代码与测试不写真实型号、固件或地址，与具体电视绑定的包名、组件和信源号只放 `launcher/app/src/main/res/values/config_glass.xml`；当前安装状态和恢复记录以父工作区文档为准。
- Java 文件名与类名一致，回归测试放 `launcher/app/src/test/` 并沿用 `*Test.java`。Python 命令行入口沿用小写连字符命名，工具测试放 `tests/test_*.py`。仓库内不放任何本机数据：临时脚本、日志、截图、报告只放父工作区的 `work/`，任务结束即清空；要保留的安装包只放父工作区 `release/`，且只留最新一个。改名或移动文件时同步更新代码、测试和文档引用。

# 维护约定

- 新增应用、快捷入口或外部信源时，统一通过 `ViewingPolicy.permit(...)` 做启动前判定，复用现有的可用时段、每日额度和一次性授权。播放中的限制检查、返回玻璃桌面和暂停请求统一由 `ViewingGuard` 处理。新增目标只适配必要的启动参数及前台识别，并实机核对新入口的禁止启动、到期返回和音画停止。
- 默认只做本地开发。安装、切屏、时段写入、权限和重启需遵循用户授权；保留原桌面与默认 HOME。
- 不提交 PIN、设备备份、日志/截图、真实地址、ADB/签名密钥或 APK；不强制添加忽略文件。提交前 `git status --short --ignored` 只应出现构建产物，并在结束前用 `./gradlew clean` 和删除 `__pycache__` 清掉。
- 不保留旧版本副本、源码压缩包、`*.bak`/`*.orig`；历史只靠 Git。上游源码只有 `upstream/` 子模块一份。
- 复用父工作区 `private/pin.json` 和上游 ADB 工具，不生成替代凭据。测试使用临时目录和模拟传输。
- Java 改动运行 `./gradlew test lintRelease assembleRelease`；管理工具改动运行根目录 unittest。无 HOME 注册、无 INTERNET 权限、无新增运行依赖，APK 小于 524288 字节。
- 不使用上游自动安装脚本，不推送远端，除非用户明确要求。
- 安装和配置核验统一运行 `tools/tv-deploy.py`，说明见 `docs/TV_DEPLOY.md`。不得用临时 Python、直接 ADB 命令或历史阶段脚本拼接同类流程；异常先修统一脚本和离线测试，不绕过其保护。设备配置只放父工作区 `tv-device.json`，显式提供目标地址，不提交设备配置、备份或报告。

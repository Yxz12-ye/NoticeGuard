# 未读守卫 · NoticeGuard

本机保存白名单应用的通知，在你确认前持续提醒。Android 10（API 29）起，包名 `top.yexkr.noticeguard`。仅通过 GitHub Releases 分发，Apache-2.0。

## 首次使用

1. 按引导开启通知使用权和发送通知权限。HyperOS 用户按页面说明开启自启动、关闭省电限制、锁定最近任务；系统页无法直达时按说明手动设置。无法可靠检测的三项由用户确认。
2. 开启「闹钟与提醒」可减少误差。仅使用可撤销的 `SCHEDULE_EXACT_ALARM`；不同时申请会自动授予的 `USE_EXACT_ALARM`，以保留用户拒绝和降级的选择。
3. 勾选发过通知的应用，或手动输入包名（微信 `com.tencent.mm`、QQ `com.tencent.mobileqq`）。默认不勾选任何应用。选择后才开始存档，不补录之前的消息。
4. 发送本地测试消息，在提醒上点「已读」。六步设置后是独立的测试完成页。跳过后仍可用，从待确认页提示或设置重新进入。

**即使进入微信并读完聊天，只要原通知是应用自行撤销，记录仍然待确认。** 不读取聊天数据库，也不判断前台应用。点原通知时若系统给出 `REASON_CLICK` 则确认；划掉原通知只暂停提醒，设置可改。划掉守卫自己的提醒不算确认。勾选、左滑、长按多选、提醒按钮和桌面小组件均可确认。点开记录可查看合并正文和忽略操作。

未识别发送人时可选择按标题、合并未知、仅存档或丢弃。仅存档、排除词和忽略时归档的旧记录在「历史 → 已过期」。规则对之后收到的通知生效，删除忽略规则不会重新激活旧记录。联系人使用原始名匹配。全局免打扰只约束本应用，不会改写源通知或绕过系统勿扰。

## 隐私与实现

- 不申请联网、网络状态、全量软件列表和生物识别权限。禁用备份与设备迁移，Room 明文保存在应用私有目录。系统通知和桌面组件可能显示私人内容，配置锁屏和桌面时请留意。
- 通知监听器只为候选应用记录包名和可见标签；未启用时不读正文。系统隐藏或脱敏的内容无法恢复。系统限制应用可见性时显示包名和首字符代替图标。
- `engine/` 将发布、移除、手工操作和闹钟事件串行处理。Room 存档、来源 key、规则及最近 2000 条不含正文的判定事件；偏好和引导状态使用 DataStore。历史搜索使用 Room FTS4，补充中文子串匹配。
- 默认 5 分钟，23:00–07:00 静音，12 次上限，24 小时未确认归档，保留 30 天。只调度最近一次到期时间，不以后台轮询保活。无待确认时停止前台服务。精确权限不足时用不精确闹钟；后台启动前台服务被限制时保留通知与闹钟，在后续事件重试。
- `ui/design/` 是唯一直接使用 Miuix 的层。Glance 组件单独使用系统资源主题。Miuix 0.9.4 固定于 `gradle/libs.versions.toml`。升级库请单独提交并附明暗主题视觉回归截图。

## 构建与测试

JDK 21、Android SDK `platforms;android-37.0`、Build Tools 36.0.0。使用仓库内 Gradle Wrapper。代理按需用 Gradle 系统属性配置，不写入应用。

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleRelease
# 连接测试手机后运行迁移测试
.\gradlew.bat connectedDebugAndroidTest
```

单测使用 JUnit，主机集成测试使用 Robolectric（首次会下载测试镜像）。Room 迁移需保留 `app/schemas` 内所有历史版本并补充迁移测试。调试 APK 在 `app/build/outputs/apk/debug/`，不配置正式密钥时 Release 为未签名文件，不供安装。

## 版本与发布

- `app/build.gradle.kts`：`versionName` 使用语义版本，例如 `1.1.0`；`versionCode` 用 **YYMMDDXX**（日期和两位当日序号，从 01 递增），例如 `26121901`。每次发版必须比此前版本大。不要对日常本地重构建自动加号。
- CI 按 `GITHUB_REPOSITORY` 生成 Releases 链接。本地默认 `Yxz12-ye/NoticeGuard`，不同仓库请设置同名环境变量。应用只发送浏览器 Intent，不进行网络请求。
- 在 GitHub Actions Secrets 配置固定密钥 `RELEASE_KEYSTORE_BASE64`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`。本地正式签名则设置 `RELEASE_STORE_FILE` 为绝对路径及后三个环境变量。不得提交密钥。Git GPG 签名与 APK 签名是两件事。
- 完成真机验收后更新 `.github/RELEASE_NOTES.md`，使用签名标签（如 `git tag -s v1.1.0 -m v1.1.0`）。推送版本标签后，CI 对校验过的同一 APK 签名并验证，再发布 APK、SHA256SUMS.txt 和说明。仅同签名且版本递增的 APK 可覆盖升级。

## 真机发布门禁

本地测试不能替代以下项目。发布前记录机型、HyperOS 版本、权限、开始结束时间及实测结果：

- 按 `docs/需求文档.md` 第 9 节逐项验证，重点覆盖微信主动撤销、同 key 连发、免打扰结束、锁屏、小组件单条/全部确认及拒绝精确权限后的降级。
- 验证自启动、无限制省电、最近任务锁定三个跳转与回退路径，验证后台服务被系统回收后 1 分钟内恢复、重启解锁后 2 分钟内重建调度。系统「强行停止」与进程回收不同，前者需手动重新打开。
- 实测精确闹钟误差 < 2 秒、空闲唤醒 ≤ 1 次/分钟、夜间 8 小时待机耗电 < 3%。受系统 Doze、厂商后台限制及通知渠道设置影响，不能仅凭构建通过断言这些指标达标。

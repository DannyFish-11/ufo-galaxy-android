# 这个目录从哪来

新的手机端以开源项目 Mika 为底座:<https://github.com/wangzan101/Mika>,Apache-2.0,原样引入 v0.1.72(提交 `cf4a1ee`)。
许可证和署名在 [LICENSE](../LICENSE)、[NOTICE](../NOTICE)、[licenses/](../licenses/)。引入时没带的只有它的 `.github/`,以及 `docs/design/prototypes/` 里四份体积大的草图(`2026-11-25-empty-chat-greeting.html`、`2026-11-25-empty-chat-ideas.html`、`2026-12-12-visual-pass.html`、`readme-draft/`)。

## 我们改了什么

| 改动 | 位置 |
|---|---|
| 手机自己的模型:没网、或没配别的模型时,聊天和操作手机都由它来。只在连不上时才换过去,密钥错、额度用完不换;网络回来自动换回 | `core/agent/ondevice/`、`Failover`、`ModelCaller`、`RetryingChatModel`;App 侧 `ondevice/`、模型页的一行 |
| 推理程序 `llama-server` 在打包时从钉死版本的 llama.cpp 编出来 | `app/llama-server.gradle`(旧手机端也引用它) |
| 跨设备:和配过对的电脑保持一条连接,两边是同一段对话;电脑交来的整件事由手机自己的智能体做,电脑要人点头时手机上弹通知;电脑要手机里的文件时也弹通知,人选了哪个就发哪个。先走局域网,不通再走 App 自带的内网(免费的 Tailscale 账号登录一次,或自己的 Headscale;不装它的 App、不占 VPN);断着的时候手机自己答,连上后把那几句交过去。手机单独就能做完的事(轻量模型看意思判断,提示词 `roles/desk_phone_alone.md`),话照样到电脑,事当场在手机上做,做完的结果马上交过去;电脑已经动手的归电脑。主界面右下角的按钮点一下就接上或断开 | `crossdevice/`(连接 `CrossDevice`、手机这一侧 `PhoneCenterHost`、前台 `CenterBrain`、判断 `AloneJudge`)、主界面的 `CrossDeviceButton`、引导里的一步、胶囊菜单的 `ArcItem.CrossDevice`、设置里的一行。协议和传输用仓库根的 `shared-protocol`、`shared-transport`,和旧手机端、手表是同一份 |
| 付款、打电话、卸载清空默认先问人 | `ApprovalStore` |
| 应用编号 `com.ufo.galaxy.phone`、名字 Galaxy,和旧手机端并排装 | `app/build.gradle.kts` |
| 界面、通知、提示词里的名字都是 Galaxy,存到手机的文件也在 Galaxy 文件夹;许可证、署名和联系原作者的那几处保留 Mika | `tools/brand_name.py` 统一换,CI 查有没有漏 |
| 空对话页不再放给原项目点 star、关注、分享的推广卡 | `ChatCopy`、`EmptyIdeas` |
| 更新和反馈指向我们自己的仓库,不会把原版当更新装上来;离线语音包仍用原项目发布的 | `MikaLinks`、`DownloadUrls` |

## 还没换掉的

- 我们还没有发布过安装包。`docs/` 里从 Releases 下载、`pipx install` 的步骤仍指向原项目,照着做装上的是原版 Mika;装这一份要自己构建:`./gradlew :app:assembleDebug`,产物在 `app/build/outputs/apk/debug/`。
- 小应用的内部地址、`mika_*` 工具名、代码包名和类名仍叫 mika:用户看不到,改了只会让跟上游合并更难。
- 旧手机端(仓库根的 `app/`)有、这里没有的:WebSocket 断了改走 TCP 直连(有意不带)。语音通话里说的话仍由手机自己答,记进对话后再交给电脑。

## 跟上游的新版本

代码包名没改,方便合并。界面文字换过名字,所以先把 `tools/brand_name.py` 拷进上游的两个版本各跑一次,再取两者之间的差异,`git apply --directory=phone --3way`。

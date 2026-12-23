# 默认数字助理

用户可以在安卓系统设置里把 Mika 选成「默认数字助理」。之后长按电源键 / 主屏幕键(或各家的角落上滑等手势)就叫出 Mika,系统同时把当前这一屏交过来,不用悬浮胶囊。这是**额外的入口**:胶囊、胶囊扇形里的「问这一屏」、按住说话、手机自带的语音识别,不管 Mika 是不是默认数字助理都和原来一样。

## 组件

- **入口**(`app/assist/`,清单里登记的全名不能改):
  - `MikaVoiceInteractionService`:系统认的那个助理服务,本身什么都不做,只是声明(`res/xml/voice_interaction.xml`:会话服务、识别服务、`supportsAssist`;锁屏上不叫出)。
  - `MikaVoiceSessionService`:每次叫出新建一个 `AssistantSession`。
  - `MikaRecognitionService`:占位的识别服务。安卓要求助理同时带一个识别服务,选成助理时系统会把「默认语音识别」一起换成它。它不识别,直接回客户端错误。
- **功能**(`app/assistant/`):
  - `AssistantSession`:会话本身,画在系统给的会话窗口里(不要悬浮窗权限);界面在 `assistant/ui/AssistantPanel.kt`。
  - `AssistScreen`:把系统交来的屏幕变成和胶囊一样的 `CapturedScreen`。
  - `AssistantRole` / `ui/AssistantRoleRow.kt`:设置里那一行。

## 叫出之后

1. `onPrepareShow` 看系统这次给不给屏幕结构(`SHOW_WITH_ASSIST`)和截图(`SHOW_WITH_SCREENSHOT`),两样都到了(或最多等 2.5 秒)就开始整理这一屏。用户在系统设置里关了「使用屏幕上的文字 / 截图」时,这两样不会给。
2. 整理(`AssistScreen.build`):
   - App:前台那个窗口的 `activityComponent`,没有就用系统给的包名;是 Mika 自己就不带屏幕。
   - 截图:系统没给,或几乎全黑(被保护的页面),按「看不到这一屏」处理,和胶囊截不到时一样。图存成 JPEG。
   - 文字:先从 `AssistStructure` 一层层取文字和说明,算成屏幕上的绝对位置(窗口偏移 + 节点位置 − 父节点滚动),中心点换成 0–999,密码框(输入类型或自动填充提示是密码)只标「密码」不取字。纯逻辑在 `core/screen/user/AssistScreenText.kt`,和胶囊共用 `UserScreenText.lines`。
   - 取不到字(很多 App 不往结构里填)时,无障碍服务开着就照胶囊的办法读界面树(`MainScreenCapture.build`),没开就对截图做本机文字识别(最多 4 秒)。
   - 这个 App 没开放给 Mika(应用访问规则)时,面板上直接问允许不允许,和胶囊同一套选择。
3. 面板:一张缩略图写着「会带上 X 这一屏」,可以点「不带」。下面是输入框、话筒和发送。话筒点一下是听写进输入框,按住约 300 毫秒是按住说话、松开就发;听写和胶囊同一个 `CapsuleTalk`,权限、识别服务不响应等的提示也是胶囊那几句。
4. 发送(`CapsuleController.handIn`,在 `capsule/CapsuleHandIn.kt`):发到 `expand()` 会展开的那张卡片里的对话(扇形里的状态入口、有急事时点胶囊打开的就是这张),和在这张卡片里用截屏按钮带上屏幕发一句一样(在跑时插话、Mika 问你时作为回答、空闲时接着最近的对话或开新的)。这和扇形里的「问这一屏」不同:那个在有任务还没结束时另开新对话,不插进那件事。助手这一路在卡片此刻不收输入(接管、确认中)时发到空闲时会用的那个对话。带屏幕时经 `chat/UserScreenSend.kt` 存图、复查开放、拼消息,这一段胶囊也改成调它。在学一个技能时照胶囊的提示拦下。发出后关掉面板,轻提示一句发到了哪。

## 和语音识别的关系

选成助理后,系统的「默认语音识别」变成 Mika 的占位服务。为了不影响 Mika 自己的听写:

- `SystemSpeech.services` 和 `SpeechServiceMic` 都不算 Mika 自己的服务。
- 默认识别是 Mika 自己时(`SystemSpeech.defaultIsSelf`,读 `Settings.Secure` 的 `voice_recognition_service`),`SystemSpeech.attempts` 不试默认入口,直接点名试手机上登记的其余服务(只有一个也试),所以手机自带的识别照常可用。
- 已知限制:**别的 App** 用系统默认识别时会直接失败,直到用户把助理换回去或在系统里另选默认识别。

## 设置

悬浮胶囊设置页底部一组「设为默认数字助理」:显示 Mika 此刻是不是(`RoleManager.isRoleHeld(ROLE_ASSISTANT)`,回到页面时重看),点了打开系统的「辅助与语音输入」,没有就「默认应用」,再没有打开设置首页。普通 App 不能自己申请这个角色;内置助手(shell)连着、还没设时多一行「用内置助手一键设置」,执行 `cmd role add-role-holder android.app.role.ASSISTANT <包名>`,和用户在系统里选效果一样。

## 没做的

- 没用 App 主动交给助理的内容(网址、结构化数据)。
- 不在锁屏上叫出;没有热词唤醒。
- 清单里的 `voice-interaction-service` 没有单独开关「要不要屏幕结构 / 截图」的属性,给不给由叫出方式和系统设置决定。

## 验证

```sh
adb shell cmd role add-role-holder android.app.role.ASSISTANT com.ufo.galaxy.phone
adb shell cmd role get-role-holders android.app.role.ASSISTANT
adb shell cmd voiceinteraction show      # 或长按电源键 / 主屏幕键
adb shell cmd role remove-role-holder android.app.role.ASSISTANT com.ufo.galaxy.phone
```

取消后系统的默认语音识别不一定自动换回原来的,需要时在系统设置里重选。

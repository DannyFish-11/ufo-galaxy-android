# 手机数据直读直写（phonedata）

模型不用打开 App，直接读写安卓自己的数据：短信、通话记录、联系人、日历、健康（Health Connect）、照片/文件、通知栏、剪贴板、设备状态、位置、使用时长、已装 App、系统设置；还能改开关、管 App、发短信。

## 工具

| 工具 | 风险 | 做什么 |
|---|---|---|
| `phone_data_read` | 只读 | `kind` 选一类：sms、sms_code、sms_thread、call_log、contacts、contact、calendar、health、media、clipboard、device_status、location、app_usage、app_storage、apps、system_setting、notifications、system_audio |
| `phone_data_write` | 写 | sms_insert / sms_mark_read / sms_delete、call_log_delete、contact_save / contact_delete、calendar_save / calendar_delete、health_write、clipboard、system_setting、toggle（wifi、bluetooth、mobile_data、airplane、location、nfc、dnd、auto_rotate）、app（force_stop、clear_data、disable、enable、uninstall、grant、revoke）、screen |
| `sms_send` | 写 | 用 SmsManager 发短信，会等系统的发送回执，最多等 30 秒 |

- 删除、卸载、清数据、发短信的审批档位是 Irreversible，其它写操作的档位是 Change。只有卸载、清数据先问用户；发短信、删一条短信／通话记录／联系人／日程直接做（群聊里起的任务、MCP、子任务不做 Irreversible 的）。
- 写操作的结果都带回读字段：`before` / `after` / `expected`、`changed`、`verified`，以及 `state_change_unconfirmed`，模型据此判断到底改成了没有。
- 短信验证码：登录等要验证码时，模型点了 App 的「获取验证码」后读 `kind=sms_code`：先看最近 2 分钟收到的，没有就每秒看一次，最多等 `seconds` 秒（默认 60），返回最新一条带验证码短信里的码、发件人和原文，`query` 可以只看某个 App 或服务名的短信；模型自己把码填进去。认码规则在 `VerificationCode`（验证码、校验码、动态码、code、OTP 这类字旁边的 4–8 位数字）。验证码不打码，所有安卓手机通用，不用任何设置；原来那套要先登记 App、控件 ID 的「短信验证码登录」已退役。
- `from`、`to` 只写日期时按手机时区算：`from` 从当天 0 点起，`to` 到当天结束（`parseTimeEnd`）。`from`、`to` 写同一天，读到的就是这一整天。带时间的值和时间戳照原样（没写时区的仍按手机时区）。

## 通知与系统声音

- `kind=notifications` 读通知栏里现有的通知。通知访问连着时从监听服务读，与主动能力开没开无关；没连上时，由内置助手跑 `dumpsys notification --noredact` 去读。
- `kind=system_audio` 录手机正在放的声音，`seconds` 为 1–600 秒。内置助手以 shell 身份向 media_projection 服务要一个投屏（不弹框），用 AudioPlaybackCapture 录，扬声器照常出声；拿不到投屏时退回 REMOTE_SUBMIX，录音期间扬声器可能没声。安卓 14 的荣耀真机上 shell 没有 MANAGE_MEDIA_PROJECTION，走的就是 REMOTE_SUBMIX。
  - 录好的 WAV 存在「音乐/Mika」里，模型用 copy_media_to_workspace 拷进工作区，再交给 audio_transcribe 转写。
  - 声明了不许被录（allowAudioPlaybackCapture=false）的 App，它的声音录不到。

## 权限：增强，不退步

- 清单里声明了所需权限（READ_SMS、SEND_SMS、通话记录、联系人、位置、媒体、MANAGE_EXTERNAL_STORAGE、PACKAGE_USAGE_STATS、WRITE_SETTINGS、QUERY_ALL_PACKAGES、health.*）。
- 每次调用前，`ShellBroker.ensure` 让内置助手（无线调试或 Shizuku 的 shell 身份）用 `pm grant` 或 `appops set` 补上缺的权限。授上一次后，之后不再经过助手。
- 权限操作（appops）设过一次就记下，之后不再经过助手；读写碰到 SecurityException 时不信这个记录，再补一次、再试一次（用户或系统可能把它又关掉了）。
- 读已装应用（`apps`、`app_storage`）时，列表里只有 Mika 自己不算读到：任何安卓上至少还有系统组件，只看得见自己说明系统不让读应用列表。这时抛 SecurityException，走上面的补授权重试，仍不行报 `permission_missing`。
- 有的系统另加「读取应用列表」运行时权限（`com.android.permission.GET_INSTALLED_APPS`，努比亚、小米等）：系统里定义了这项权限时，`Apps`、`Usage` 两组把它算进去，由助手 `pm grant` 补上；原版安卓没有这项权限，不算。努比亚安卓 16 上实测：没授权时 `getInstalledApplications` 只返回自己，`queryIntentActivities`（桌面入口）不受影响。
- 内置助手每次连上，`PhoneDataAutoGrant` 就经它把各组权限一次补齐，不占设置里的一行。
- 标准接口写不进去的，改由助手以 shell 身份去做，例如非默认短信 App 写短信库、`settings put`、`svc`、`pm`、`cmd`、`dumpsys notification`。
- 授不上、助手也不在时，如实返回 `permission_missing` / `shell_unavailable`。模型这时照旧去操作 App 的界面。原有的工具（phone_add_calendar_event、phone_system_command、notices_read）一个没动。

## 代码

- core：`core/cap/phonedata/PhoneData.kt`，包含工具、PhoneDataPort 和能力说明；提示词在 `prompts/{tools,entries,capabilities}/phone*`。
- app：`cap/phonedata/`，其中 AndroidPhoneData 负责分发，ShellBroker 负责授权，CommsData、CalendarData、HealthData、DeviceData、NotificationData 各管一类数据。
- 健康数据走安卓 14 自带的 Health Connect，不加依赖。权限说明页用 `.HealthPermissionsRationale` 这个 activity-alias。厂商把数据只留在自家 App 里时结果为空，模型改去开那个 App。

# 接手用户屏幕上的 App

用户说「帮我在这个页面……」「这个 App 里……」时，模型调用 `phone_take_user_app`。它把用户屏幕（主屏，display 0）最上面那个 App 的任务整个挪进 Mika 的虚拟屏，停在用户正看的那一页，不重新打开。之后模型照常读屏、点击、输入，用户的屏幕腾出来可以继续用。

## 流程

1. **`phone_take_user_app`**：用内置助手查主屏最上面的任务和它的包名，跳过桌面、系统界面和 Mika 自己。然后调用 `moveTask(task, Mika 的屏)`，等它到最上面，再把它设成这次任务的目标 App（`_target`）。
2. **兜底**：系统不让挪、或任务刚好没了时，退回今天的做法，在 Mika 的屏上照常打开同一个 App（`openApp`），结果里说明「可能不在用户刚才那一页」。主屏上什么 App 都没有时，返回 `no_user_app`，模型去问用户要哪个 App。
3. **做完**：提示词要求模型用 `ask_user` 问用户「放回你的屏幕？」。用户说要，就调用 `phone_present_to_user`。这一步先放下目标（免得「目标被挪走」的看守把它拉回来），再把任务挪到主屏最上面；挪不动时恢复目标并如实报错。
4. **不放回**：用户不要放回时，App 照旧按 `phone_app_after_task` 的去留规则在任务结束时处理，默认留在后台。

## 代码

- core：`cap/phone/UserScreenTools.kt`（TakeUserApp、PresentToUser），`ScreenPort.takeUserApp` / `presentToUser` 默认 unsupported。AppAccessScreenPort 和 LazyPhoneScreen 原样转交。
- app：`cap/phone/a11y/UserAppHandoff.kt`，由 AndroidScreen 持有。
- 原有路径都没动：`hand_to_user`（临时交给用户、再拿回来）、ScreenSpill 把 Mika 自己弹到主屏的 App 拉回、任务结束时的 finishDisplay。

## 还没做

在主屏上原地操作（不挪任务，直接点用户的屏幕）。现在所有动作都对着 Mika 的虚拟屏；改成能对 display 0 操作要动 AgentDisplay 和截图、读屏整条链，这次只用「照常在 Mika 的屏上打开」兜底。

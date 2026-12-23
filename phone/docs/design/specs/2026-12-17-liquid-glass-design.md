# 液态玻璃（Liquid Glass）设计

## 目标与原因

把界面里的玻璃统一成一套「液态」语言：卡片/面板/控件/悬浮件都用同一台引擎渲染的磨砂玻璃，hero 面（状态卡、对话框、更新胶囊）用真折射 + 色散。用户已在高保真 demo 中确认「液态」方向（三个候选：实色 / 磨砂 / 液态，选中液态）。

现在的三套玻璃各自为政，观感不一致：

1. `Surfaces.kt` 的 `GlassBar` / `GlassSurface` —— 自绘 `GraphicsLayer` 背景 + `BlurEffect(30px)`；
2. `chat/ui/DrawerGlass.kt` 的 `Modifier.glass()` —— Haze 库，blur 22dp + 镜面高光边 + 按压弹簧（观感最好）；
3. `about/ui/UpdateGlassSurface.kt` —— `RuntimeShader` 真折射（仅更新页两个胶囊）。

## 范围

- 建一套统一的玻璃引擎和材料 token，把上面三套收敛到同一个 API。
- 把共享组件（卡片、分组、状态卡、按钮、分段、胶囊、输入栏、浮钮）玻璃化，让整个 app 一致地变成「液态」。
- hero 面（状态卡、对话框）用折射；其余用模糊。

## 非目标

- 不改字号、间距、行高、圆角的既有 token。
- 不新增默认壁纸；玻璃只糊「已有的背景图 / 滚动到玻璃后面的内容」，页面底色保持现状（后续可再议）。
- 不改 29 个功能模块逐个页面；通过共享组件一次生效。
- 不破坏 Android 12 以下设备的实色降级。

## 实现方式

### 引擎：Haze 为主 + RuntimeShader 折射为辅

- **主模糊引擎用 Haze**（已有依赖 `dev.chrisbanes.haze:haze:1.2.2`）：`HazeState` + `hazeSource`（标背景）+ `hazeEffect`（标玻璃）。Mika 的 `LocalGlassHaze` 让任何组件都能就近取到同一块玻璃状态，**不需要逐卡片传 backdrop**——这是让整 app 玻璃化、又不改动 300+ 个调用点的关键。
- **折射（hero）用 `RuntimeShader`**：沿用 `UpdateGlassSurface` 的 AGSL 折射 + 色散 + 饱和，喂给它一块本地 `GraphicsLayer` 捕获的背景；Android 13+ 生效，否则退回 Haze 模糊。

### 统一材料 token

新增 `GlassMaterial`（blur / tint / refraction / dispersion / saturation / rim / specular）与预设：

- `Bar`（输入栏/底栏/浮钮）：blur 22、tint 深 0.55 / 浅白 0.78；
- `Surface`（小玻璃块）：更透一档；
- `Panel`（卡片/分组）：blur 24、tint 0.62，保证文字可读；
- `Hero`（状态卡/对话框）：blur 12 + refraction 1.35 + dispersion 0.18 + saturation 1.45。

镜面高光边统一成一条规则：浅色 = 上沿白高光 + 下沿暗发丝；深色 = 一圈白发丝渐变。按压统一弹簧（dampingRatio 0.5 / stiffness 600）。

### 降级链

- Android < 12：实色卡片底（现状）；
- Android 12+：Haze 模糊；
- Android 13+ 且材料带折射：折射 + 模糊。

## 验证

- 迁移后 `:app:assembleDebug` 通过，现有 Compose 测试不回归（玻璃的实色降级路径在测试环境走实色）。
- 真机截图：设置页、首页、聊天页在深/浅色下都符合 demo 里的「液态」观感。

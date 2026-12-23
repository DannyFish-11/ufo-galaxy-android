# 自定义 logo（App 内与悬浮窗）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 用户在「语言与外观」里从相册选一张图，App 内和悬浮胶囊的 Mika 标志当场换成它，可恢复默认；关于页保持原 logo。

**Architecture:** 照搬背景图片（`ui/theme/SkinImage.kt`）：图存 `files/logo/logo.webp`，`FeatureFlags` 存版本号并提供变化流；一个 `rememberMikaLogoPainter()` 按版本号读图，没有就用 `R.drawable.mika_launcher_art`，所有要跟着换的地方都用它。

**Tech Stack:** Kotlin、Jetpack Compose、`ImageDecoder`、SharedPreferences（`FeatureFlags`）、JUnit（app 单元测试用 `FeatureFlagsCapsuleTest.MemoryPrefs`）。

**Spec:** `docs/design/specs/2026-11-30-custom-logo-design.md`

## Global Constraints

- 存储路径 `files/logo/logo.webp`，正方形，边长不超过 512px，重新编码（不带 EXIF），保留透明。
- 版本号 0 表示默认 logo；偏好键名 `logo_version`。
- 关于页（`about/ui/AboutScreen.kt`）不改，始终原 logo。
- 不动桌面图标、通知小图标、App 名称。
- 新字符串要进全部 13 个 `strings_settings.xml`（`StringResourcesTest` 要求各语言键一致，非中日语言不能留汉字）。

## Review Focus

1. 很大的照片（几千万像素）→ 不应内存溢出：解码时就按目标尺寸缩小（Task 1 真机步骤用一张原相机大图）。
2. 竖图或横图 → 居中裁成正方形，不变形（Task 1 `squareCrop` 测试）。
3. 版本号还在但文件没了（如清理、恢复备份）→ 回到默认 logo，不显示空白（Task 2 真机步骤：删文件后重进）。
4. 悬浮胶囊正在显示时换图或恢复默认 → 胶囊当场刷新（Task 3 真机步骤）。
5. 读不出的文件 → 提示失败，原来的 logo 不动（Task 1 `import` 失败返回 false，Task 3 Toast）。

---

### Task 1: 存储——版本号与导入

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/settings/FeatureFlags.kt`（挨着 skin 那段加；companion 里加键）
- Create: `app/src/main/java/com/wangzan101/mika/ui/theme/LogoImage.kt`
- Test: `app/src/test/java/com/wangzan101/mika/settings/FeatureFlagsLogoTest.kt`
- Test: `app/src/test/java/com/wangzan101/mika/ui/theme/LogoImageTest.kt`

**Interfaces:**
- Produces（`FeatureFlags`）：`fun logoVersion(): Long`、`fun logoVersionChanges(): Flow<Long>`（`callbackFlow` + `distinctUntilChanged`，同 `skinChanges`）、`fun setLogoVersion(version: Long)`（`commit()`）。
- Produces（`object LogoImage`）：`suspend fun import(context: Context, uri: Uri): Boolean`、`fun clear(context: Context)`、`fun load(context: Context, version: Long): ImageBitmap?`（version 为 0 或文件读不出返回 null；进程内只缓存一份，按版本号）、`fun squareCrop(width: Int, height: Int): LogoCrop`、`data class LogoCrop(val left: Int, val top: Int, val side: Int)`、`const val SIDE = 512`。

- [ ] **Step 1: 写失败的测试**

```kotlin
// FeatureFlagsLogoTest
@Test fun logoVersionDefaultsToZeroAndRoundTrips() {
    val flags = FeatureFlags(MemoryPrefs())
    assertEquals(0L, flags.logoVersion())
    flags.setLogoVersion(42L)
    assertEquals(42L, flags.logoVersion())
}
@Test fun logoVersionChangesEmitsNewVersion() = runBlocking {
    val flags = FeatureFlags(MemoryPrefs())
    val seen = async { flags.logoVersionChanges().take(2).toList() }
    yield(); flags.setLogoVersion(7L)
    assertEquals(listOf(0L, 7L), seen.await())
}

// LogoImageTest
@Test fun squareCropCentersLandscape() = assertEquals(LogoCrop(200, 0, 600), LogoImage.squareCrop(1000, 600))
@Test fun squareCropCentersPortrait() = assertEquals(LogoCrop(0, 200, 600), LogoImage.squareCrop(600, 1000))
@Test fun squareCropKeepsSquare() = assertEquals(LogoCrop(0, 0, 512), LogoImage.squareCrop(512, 512))
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :app:testDebugUnitTest --tests '*FeatureFlagsLogoTest' --tests '*LogoImageTest'`
Expected: 编译失败（`logoVersion`、`LogoImage` 未定义）

- [ ] **Step 3: 实现 `FeatureFlags` 三个方法和 `LogoImage`**

`import`：`ImageDecoder` 解码时用 `setTargetSize` 让短边缩到不超过 `SIDE`（软件分配器），再按 `squareCrop` 切出正方形，`WEBP_LOSSY`（≥ 安卓 11，否则 `WEBP`）质量 90 写临时文件再改名；成功后 `setLogoVersion(System.currentTimeMillis())`。异常返回 false，原文件不动。`clear`：版本置 0、删文件、清缓存。

- [ ] **Step 4: 跑测试确认通过**

Run: 同 Step 2
Expected: PASS

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/wangzan101/mika/settings/FeatureFlags.kt app/src/main/java/com/wangzan101/mika/ui/theme/LogoImage.kt app/src/test/java/com/wangzan101/mika/settings/FeatureFlagsLogoTest.kt app/src/test/java/com/wangzan101/mika/ui/theme/LogoImageTest.kt
git commit -m "自定义 logo：存图与版本号"
```

### Task 2: 显示——各处换用可变 logo

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/ui/components/Logo.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/AppNebula.kt:93`
- Modify: `app/src/main/java/com/wangzan101/mika/setup/ui/WelcomeScreen.kt:54`
- 不改：`app/src/main/java/com/wangzan101/mika/about/ui/AboutScreen.kt`

**Interfaces:**
- Consumes：Task 1 的 `FeatureFlags.logoVersionChanges()`、`LogoImage.load(...)`。
- Produces：`@Composable fun rememberMikaLogoPainter(): Painter`（在 `Logo.kt`）。`MikaLogo` 签名不变。

- [ ] **Step 1: 在 `Logo.kt` 加 `rememberMikaLogoPainter()`，`MikaLogo` 改用它**

按版本号 `produceState` 在 IO 线程 `LogoImage.load`，拿到就 `BitmapPainter`，否则 `painterResource(R.drawable.mika_launcher_art)`。

- [ ] **Step 2: `AppNebula.kt`、`WelcomeScreen.kt` 的 `painterResource(R.drawable.mika_launcher_art)` 换成 `rememberMikaLogoPainter()`**

- [ ] **Step 3: 编译**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: 提交**

```bash
git add app/src/main/java/com/wangzan101/mika/ui/components/Logo.kt app/src/main/java/com/wangzan101/mika/chat/ui/AppNebula.kt app/src/main/java/com/wangzan101/mika/setup/ui/WelcomeScreen.kt
git commit -m "自定义 logo：App 内与悬浮胶囊跟着换"
```

### Task 3: 设置入口与真机验证

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/LanguageScreen.kt`（背景图片组之后）
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/SettingsFocusKey.kt`（加 `LOGO`）
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/SettingsSearchIndex.kt`（照 `BACKGROUND_SKIN` 那条加一条）
- Modify: 13 个 `app/src/main/res/values*/strings_settings.xml`

**Interfaces:**
- Consumes：Task 1 的 `LogoImage.import/clear`、`FeatureFlags.logoVersionChanges()`；Task 2 的 `MikaLogo`。

- [ ] **Step 1: 加字符串（中文原文；英文及其他语言照意翻译，繁体对应简体）**

| 键 | 简体 |
|---|---|
| `logo_group` | Logo |
| `logo_pick` | 从相册选一张 |
| `logo_change` | 换一张 |
| `logo_reset` | 恢复默认 logo |
| `logo_failed` | 这张图片读不出来 |
| `logo_about` | 悬浮胶囊和 App 里的 logo 会换成这张图，桌面图标不变。 |

- [ ] **Step 2: 在 `LanguageScreen` 加「Logo」组**

一行：没换过 `logo_pick`，换过 `logo_change`，行尾 `MikaLogo(28.dp)` 预览；换过时再加一行 `logo_reset` 调 `LogoImage.clear`；组下 `FooterNote(logo_about)`。选图用 `PickVisualMedia.ImageOnly`，`import` 返回 false 时 Toast `logo_failed`。组加 `focusHighlightTarget(SettingsFocusKey.LOGO)`。

- [ ] **Step 3: 跑字符串和设置相关测试**

Run: `./gradlew :app:testDebugUnitTest --tests '*StringResourcesTest' --tests '*Settings*'`
Expected: PASS

- [ ] **Step 4: 真机验证**

装到测试机：选一张原相机大图（竖图）→ 设置预览、侧栏、空对话星云、悬浮胶囊都换成居中正方形的新图；胶囊开着时恢复默认 → 当场换回；关于页始终原 logo；`adb shell run-as` 删掉 `files/logo/logo.webp` 后重进 → 显示默认 logo。

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/wangzan101/mika/settings/ui app/src/main/res
git commit -m "自定义 logo：语言与外观里可选图、恢复默认"
```

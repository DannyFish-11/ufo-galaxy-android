package com.wangzan101.mika.capsule.region

import com.wangzan101.mika.capsule.ArcItem
import com.wangzan101.mika.capsule.CapsuleKind
import com.wangzan101.mika.capsule.LaunchEntry
import com.wangzan101.mika.capsule.LaunchSlot
import com.wangzan101.mika.core.screen.uistate.UiElement
import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import com.wangzan101.mika.core.screen.uistate.normalize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 区域截图:选区映射、裁剪、文字脱敏、长短按和取消后的输入状态。 */
class RegionCaptureTest {
    @Test fun longPressDoesNotAlsoClickAndShortPressStillClicks() {
        val press = CameraPress(slopPx = 8f)
        press.down()
        assertTrue(press.longPress())
        assertEquals(CameraPress.Release.Ignore, press.up())
        press.down()
        assertEquals(CameraPress.Release.Click, press.up())
    }

    @Test fun slidingOffBeforeTheTimeoutIsNeitherClickNorLongPress() {
        val press = CameraPress(slopPx = 8f)
        press.down()
        assertEquals(CameraPress.Phase.Drag, press.move(20f))
        assertFalse(press.longPress())
        assertEquals(CameraPress.Release.Ignore, press.up())
    }

    @Test fun cancelDropsThePress() {
        val press = CameraPress(slopPx = 8f)
        press.down()
        press.cancel()
        assertEquals(CameraPress.Release.Ignore, press.up())
    }

    @Test fun identicalSizesAreOneToOneAndScaledDisplaysMapBack() {
        val same = FrameMap.of(1080, 2400, 1080, 2400)
        assertEquals(1f, same.scale)
        assertEquals(0f, same.originX)
        assertEquals(100f to 200f, same.viewToBitmap(100f, 200f))

        // 1440×3200 的截图铺在 1080×2400 的视图上,宽高比相同,贴满而不是缩成编辑器
        val scaled = FrameMap.of(1080, 2400, 1440, 3200)
        assertEquals(0f, scaled.originX)
        assertEquals(0f, scaled.originY)
        assertEquals(100f, scaled.viewToBitmap(75f, 150f)!!.first, 0.01f)
        assertEquals(200f, scaled.viewToBitmap(75f, 150f)!!.second, 0.01f)
        val (edgeX, edgeY) = scaled.viewToBitmapClamped(1080f, 2400f)
        assertEquals(1440f, edgeX, 0.01f)
        assertEquals(3200f, edgeY, 0.01f)
    }

    @Test fun letterboxOutsideTheImageIsNotPartOfTheBitmap() {
        val map = FrameMap.of(1000, 2200, 1000, 2000)
        assertEquals(100f, map.originY, 0.01f)
        assertNull(map.viewToBitmap(0f, 50f))
        assertEquals(0f to 0f, map.viewToBitmap(0f, 100f))
        assertEquals(0f to 0f, map.viewToBitmapClamped(0f, 50f))
    }

    @Test fun rotationChangesAspectButInsetJitterDoesNot() {
        assertTrue(aspectShift(1080, 2400, 2400, 1080))
        assertFalse(aspectShift(1080, 2400, 1080, 2410))
    }

    @Test fun hintPlaysOnceThenTouchOrRedrawLeavesABlankCanvas() {
        val map = FrameMap.of(200, 400, 200, 400)
        var flow = RegionFlow.start(200, 400)
        assertEquals(RegionStage.Hint, flow.stage)
        assertEquals(RegionChrome.None, flow.chrome)
        val mid = flow.hintFrame(HintMotion.DRAW_MS / 2, 360, 780)
        assertNotNull(mid)
        assertTrue(mid!!.opacity == 1f)
        assertTrue(mid.right > mid.left && mid.bottom > mid.top)
        val paused = HintMotion.frame(HintMotion.DRAW_MS + HintMotion.PAUSE_MS / 2, 360, 780)
        assertEquals(1f, paused!!.opacity)
        assertEquals(360f * HintMotion.END_X, paused.fingerX, 1f)
        val fading = HintMotion.frame(HintMotion.DRAW_MS + HintMotion.PAUSE_MS + HintMotion.FADE_MS / 2, 360, 780)
        assertTrue(fading!!.opacity in 0.4f..0.6f)
        assertNull(HintMotion.frame(HintMotion.TOTAL_MS, 360, 780))

        flow = flow.pointerDown(map, 20f, 30f, 16f)
        assertEquals(RegionStage.Dragging, flow.stage)
        assertEquals(RegionChrome.None, flow.chrome)
        assertTrue(flow.hintConsumed)
        assertNull(flow.hintFrame(100, 360, 780))

        var played = RegionFlow.start(200, 400).afterHintClock(HintMotion.TOTAL_MS, 360, 780)
        assertEquals(RegionStage.Idle, played.stage)
        assertTrue(played.hintConsumed)
        played = played.redraw()
        assertEquals(RegionStage.Idle, played.stage)
        assertNull(played.hintFrame(0, 360, 780))
        assertEquals(RegionChrome.None, played.chrome)
    }

    @Test fun toolbarAppearsOnlyAfterFingerUpAndRedrawDoesNotReplayTheHint() {
        val map = FrameMap.of(200, 400, 200, 400)
        var flow = RegionFlow.start(200, 400).skipHint()
        assertEquals(RegionChrome.None, flow.chrome)
        flow = flow.pointerDown(map, 10f, 20f, 16f)
        flow = flow.pointerMove(map, 120f, 200f)
        assertEquals(RegionStage.Dragging, flow.stage)
        assertEquals(RegionChrome.None, flow.chrome)
        flow = flow.pointerUp(map)
        assertEquals(RegionStage.Selected, flow.stage)
        assertEquals(RegionChrome.Actions, flow.chrome)
        assertEquals(PxRect(10, 20, 120, 200), flow.model.selection)

        flow = flow.redraw()
        assertEquals(RegionStage.Idle, flow.stage)
        assertEquals(RegionChrome.None, flow.chrome)
        assertNull(flow.model.selection)
        assertTrue(flow.hintConsumed)
        assertNull(flow.hintFrame(0, 200, 400))
    }

    @Test fun dragClampsToTheBitmapAndATinyDragDoesNotCount() {
        val map = FrameMap.of(200, 400, 200, 400)
        var flow = RegionFlow.start(200, 400).skipHint()
        flow = flow.pointerDown(map, 10f, 20f, 16f)
        flow = flow.pointerMove(map, 500f, 900f)
        flow = flow.pointerUp(map)
        assertEquals(PxRect(10, 20, 200, 400), flow.model.selection)
        assertEquals(flow.model.selection, confirmedCrop(flow.model))

        var tiny = RegionFlow.start(200, 400).skipHint()
        tiny = tiny.pointerDown(map, 10f, 10f, 16f)
        tiny = tiny.pointerMove(map, 14f, 16f)
        tiny = tiny.pointerUp(map)
        assertNull(tiny.model.selection)
        assertEquals(RegionStage.Idle, tiny.stage)
        assertEquals(RegionChrome.None, tiny.chrome)

        var tap = RegionFlow.start(200, 400).skipHint()
        tap = tap.pointerDown(map, 10f, 10f, 16f)
        tap = tap.pointerUp(map)
        assertNull(tap.model.selection)
    }

    @Test fun selectionCanMoveAndResizeWithoutLeavingTheScreen() {
        val map = FrameMap.of(200, 400, 200, 400)
        var flow = RegionFlow(
            stage = RegionStage.Selected,
            model = EditorModel(200, 400, selection = PxRect(10, 20, 80, 100)),
            hintConsumed = true,
        )
        flow = flow.pointerDown(map, 40f, 60f, 10f)
        assertEquals(BoxHandle.Move, flow.model.drag?.handle)
        assertEquals(RegionChrome.None, flow.chrome)
        flow = flow.pointerMove(map, 70f, 70f)
        flow = flow.pointerUp(map)
        assertEquals(PxRect(40, 30, 110, 110), flow.model.selection)
        assertEquals(RegionChrome.Actions, flow.chrome)

        flow = flow.pointerDown(map, 110f, 70f, 16f)
        assertEquals(BoxHandle.E, flow.model.drag?.handle)
        flow = flow.pointerMove(map, 300f, 70f)
        flow = flow.pointerUp(map)
        assertEquals(200, flow.model.selection!!.r)
        assertEquals(40, flow.model.selection!!.l)
    }

    @Test fun aSecondDragOutsideReplacesTheSelection() {
        val map = FrameMap.of(200, 400, 200, 400)
        var flow = RegionFlow(
            stage = RegionStage.Selected,
            model = EditorModel(200, 400, selection = PxRect(10, 20, 40, 50)),
            hintConsumed = true,
        )
        flow = flow.pointerDown(map, 100f, 100f, 12f)
        assertEquals(BoxHandle.Create, flow.model.drag?.handle)
        flow = flow.pointerMove(map, 160f, 180f)
        flow = flow.pointerUp(map)
        assertEquals(PxRect(100, 100, 160, 180), flow.model.selection)
        assertEquals(RegionChrome.Actions, flow.chrome)
    }

    @Test fun editToolsAndMarkPopoverDoNotStartAnotherCapture() {
        val map = FrameMap.of(200, 400, 200, 400)
        var flow = RegionFlow(
            stage = RegionStage.Selected,
            model = EditorModel(200, 400, selection = PxRect(0, 0, 100, 100)),
            hintConsumed = true,
        )
        assertEquals(RegionChrome.Actions, flow.chrome)
        flow = flow.edit()
        assertEquals(RegionStage.Editing, flow.stage)
        assertEquals(RegionChrome.Tools, flow.chrome)
        assertFalse(flow.markMenu)
        flow = flow.toggleMarkMenu()
        assertTrue(flow.markMenu)
        flow = flow.pick(RegionTool.Box)
        assertFalse(flow.markMenu)
        assertEquals(RegionTool.Box, flow.tool)
        val selection = flow.model.selection
        flow = flow.pointerDown(map, 10f, 10f, 12f)
        flow = flow.pointerMove(map, 40f, 50f)
        flow = flow.pointerUp(map)
        assertEquals(selection, flow.model.selection)
        assertTrue(flow.model.marks.single() is RegionMark.Box)
        assertEquals(RegionChrome.Tools, flow.chrome)

        flow = flow.pick(RegionTool.Mosaic)
        assertEquals(RegionTool.Mosaic, flow.tool)
        assertNull(flow.model.selected)
        flow = flow.pointerDown(map, 70f, 20f, 12f)
        flow = flow.pointerMove(map, 90f, 40f)
        assertEquals(1, flow.model.marks.size)
        assertNotNull(flow.previewMosaic())
        flow = flow.pointerUp(map)
        assertNull(flow.previewMosaic())
        flow = flow.pick(RegionTool.Arrow)
        flow = flow.pointerDown(map, 55f, 55f, 12f)
        flow = flow.pointerMove(map, 80f, 85f)
        assertNotNull(flow.previewArrow())
        assertEquals(2, flow.model.marks.size)
        flow = flow.pointerUp(map)
        assertNull(flow.previewArrow())
        assertEquals(3, flow.model.marks.size)
        assertTrue(flow.model.marks[0] is RegionMark.Box)
        assertTrue(flow.model.marks[1] is RegionMark.Mosaic)
        assertTrue(flow.model.marks[2] is RegionMark.Arrow)
        assertTrue(flow.model.marks.all { mark ->
            val rect = when (mark) {
                is RegionMark.Box -> mark.rect
                is RegionMark.Mosaic -> PxRect(0, 0, 100, 100)
                is RegionMark.Arrow -> PxRect(
                    minOf(mark.x1, mark.x2).toInt(), minOf(mark.y1, mark.y2).toInt(),
                    maxOf(mark.x1, mark.x2).toInt() + 1, maxOf(mark.y1, mark.y2).toInt() + 1,
                )
                else -> return@all false
            }
            PxRect(0, 0, 100, 100).contains(rect, tolerance = 2)
        })
        assertEquals(listOf(RegionTool.Box, RegionTool.Oval, RegionTool.Arrow), editorMarkTools)
        assertFalse(editorMarkTools.contains(RegionTool.Smear))
        assertEquals(PxRect(0, 0, 100, 100), confirmedCrop(flow.model))
        assertEquals(RegionDelivery.Pending, regionDelivery(RegionEdit(flow.model.selection!!, flow.model.marks)))
    }

    @Test fun editorCancelDiscardsMarksAndUndoPopsOneStep() {
        val map = FrameMap.of(200, 400, 200, 400)
        var flow = RegionFlow(
            stage = RegionStage.Selected,
            model = EditorModel(200, 400, selection = PxRect(0, 0, 160, 160)),
            hintConsumed = true,
        )
        flow = flow.edit()
        assertEquals(RegionStage.Editing, flow.stage)
        assertEquals(RegionTool.Mosaic, flow.tool)
        assertTrue(flow.model.marks.isEmpty())
        flow = flow.pointerDown(map, 20f, 20f, 12f)
        flow = flow.pointerMove(map, 80f, 70f)
        flow = flow.pointerUp(map)
        flow = flow.pick(RegionTool.Box)
        flow = flow.pointerDown(map, 30f, 90f, 12f)
        flow = flow.pointerMove(map, 100f, 140f)
        flow = flow.pointerUp(map)
        assertEquals(2, flow.model.marks.size)
        flow = flow.undo()
        assertEquals(1, flow.model.marks.size)
        assertTrue(flow.model.marks.single() is RegionMark.Mosaic)
        flow = flow.undo()
        assertTrue(flow.model.marks.isEmpty())
        assertEquals(flow, flow.undo())
        flow = flow.pick(RegionTool.Arrow)
        flow = flow.pointerDown(map, 20f, 20f, 12f)
        flow = flow.pointerMove(map, 90f, 90f)
        flow = flow.pointerUp(map)
        assertEquals(1, flow.model.marks.size)
        flow = flow.discardEdit()
        assertEquals(RegionStage.Selected, flow.stage)
        assertEquals(RegionChrome.Actions, flow.chrome)
        assertTrue(flow.model.marks.isEmpty())
        assertEquals(PxRect(0, 0, 160, 160), flow.model.selection)
        assertTrue(flow.hintConsumed)
        assertNull(flow.hintFrame(0, 200, 400))
        assertEquals(RegionDelivery.Restore, regionDelivery(null))
    }

    @Test fun cropFitsWithoutStretchingAndMapsBackIntoTheSelection() {
        val dst = fitCrop(200f, 200f, cropW = 100, cropH = 50, padL = 0f, padT = 0f, padR = 0f, padB = 0f)
        assertNotNull(dst)
        assertEquals(200f, dst!!.width, 0.01f)
        assertEquals(100f, dst.height, 0.01f)
        assertEquals(0f, dst.l, 0.01f)
        assertEquals(50f, dst.t, 0.01f)
        val crop = PxRect(10, 20, 110, 70)
        val map = cropFrame(200, 200, 400, 800, crop, dst)
        val (x, y) = map.viewToBitmap(dst.l, dst.t)!!
        assertEquals(10f, x, 0.6f)
        assertEquals(20f, y, 0.6f)
        val (x2, y2) = map.viewToBitmap(dst.r, dst.b)!!
        assertEquals(110f, x2, 0.6f)
        assertEquals(70f, y2, 0.6f)
    }

    @Test fun circleArrowHeadAndBrushSizeStayOnTheCrop() {
        val map = FrameMap.of(200, 400, 200, 400)
        var flow = RegionFlow(
            stage = RegionStage.Selected,
            model = EditorModel(200, 400, selection = PxRect(0, 0, 160, 160)),
            hintConsumed = true,
        ).edit().pick(RegionTool.Oval)
        flow = flow.pointerDown(map, 30f, 40f, 12f)
        flow = flow.pointerMove(map, 90f, 110f)
        assertNotNull(flow.previewOval())
        assertTrue(flow.model.marks.isEmpty())
        flow = flow.pointerUp(map)
        val oval = flow.model.marks.single() as RegionMark.Oval
        assertNull(flow.previewOval())
        assertEquals(0, flow.model.selected)
        assertTrue(PxRect(0, 0, 160, 160).contains(oval.rect))
        val head = arrowHead(0f, 0f, 100f, 0f)
        assertNotNull(head)
        assertEquals(100f, head!!.tipX, 0.1f)
        assertTrue(kotlin.math.abs(head.leftY) > 4f)
        assertTrue(kotlin.math.abs(head.rightY) > 4f)
        val mid = brushRadius(0.5f, PxRect(0, 0, 160, 160))
        flow = flow.setBrush(1f).pick(RegionTool.Mosaic)
        flow = flow.pointerDown(map, 20f, 20f, 12f)
        flow = flow.pointerMove(map, 80f, 30f)
        flow = flow.pointerUp(map)
        val stroke = flow.model.marks.last() as RegionMark.Mosaic
        assertTrue(stroke.radius > mid)
        val sw = 8
        val pixels = IntArray(sw * sw) { 0xFF00FF00.toInt() }
        pixels[1 * sw + 1] = 0xFF000000.toInt()
        pixels[1 * sw + 2] = 0xFFFFFFFF.toInt()
        pixels[2 * sw + 1] = 0xFF000000.toInt()
        pixels[2 * sw + 2] = 0xFFFFFFFF.toInt()
        val painted = mosaicStrokePixels(pixels, sw, sw, listOf(1.5f to 1.5f, 2.5f to 1.5f), radius = 1.2f)
        val flat = painted[1 * sw + 1]
        assertNotEquals(0xFF000000.toInt(), flat)
        assertNotEquals(0xFFFFFFFF.toInt(), flat)
        assertNotEquals(0xFF00FF00.toInt(), flat)
        assertEquals(0xFF00FF00.toInt(), painted[7 * sw + 7])
        val centroidY = (head.leftY + head.rightY + head.tipY) / 3f
        assertEquals(0f, centroidY, 0.1f)
        assertTrue(kotlin.math.abs(head.leftY - head.tipY) > 4f)
    }

    @Test fun movingAShapeIsASingleUndoStep() {
        val map = FrameMap.of(200, 400, 200, 400)
        var flow = RegionFlow(
            stage = RegionStage.Editing,
            tool = RegionTool.Box,
            model = EditorModel(200, 400, selection = PxRect(0, 0, 180, 180)),
            hintConsumed = true,
        )
        flow = flow.pointerDown(map, 20f, 20f, 16f)
        flow = flow.pointerMove(map, 80f, 90f)
        flow = flow.pointerUp(map)
        val original = flow.model.marks
        flow = flow.pointerDown(map, 50f, 50f, 16f)
        assertEquals(BoxHandle.Move, flow.model.drag?.handle)
        flow = flow.pointerMove(map, 70f, 60f)
        val during = flow.model.marks.single() as RegionMark.Box
        assertTrue(during.rect.l > (original.single() as RegionMark.Box).rect.l)
        assertNull(flow.previewBox())
        flow = flow.pointerUp(map)
        assertEquals(during, flow.model.marks.single())
        val moved = flow.model.marks.single() as RegionMark.Box
        flow = flow.pointerDown(map, moved.rect.r.toFloat(), moved.rect.b.toFloat(), 16f)
        assertEquals(BoxHandle.SE, flow.model.drag?.handle)
        flow = flow.pointerMove(map, moved.rect.r + 24f, moved.rect.b + 16f)
        flow = flow.pointerUp(map)
        val resized = flow.model.marks.single() as RegionMark.Box
        assertTrue(resized.rect.r > moved.rect.r)
        assertTrue(resized.rect.b > moved.rect.b)
        assertEquals(2, flow.history.size)
        assertEquals(0, flow.model.selected)
        assertTrue(flow.model.marks.all { it is RegionMark.Box })
        flow = flow.pick(RegionTool.Arrow)
        assertNull(flow.model.selected)
        flow = flow.undo()
        assertEquals(original, flow.model.marks)
        assertNull(flow.model.selected)
    }

    @Test fun doneStagesAPendingPictureAndCancelRestoresTheDraft() {
        val crop = PxRect(10, 20, 120, 200)
        val edit = RegionEdit(crop, emptyList())
        assertEquals(RegionDelivery.Pending, regionDelivery(edit))
        assertEquals(RegionDelivery.Restore, regionDelivery(null))
        assertEquals(RegionDelivery.Restore, regionDelivery(RegionEdit(PxRect(0, 0, 4, 4), emptyList())))
        val previous = RegionInputState("你好，别删", open = true, screenToken = "old")
        assertEquals(previous, regionInputAfter(previous, null))
        val confirmed = regionInputAfter(previous, "region")
        assertEquals("你好，别删", confirmed.draft)
        assertTrue(confirmed.open)
        assertEquals("region", confirmed.screenToken)
        val empty = RegionInputState("还在", open = false, screenToken = null)
        assertEquals(empty, regionInputAfter(empty, null))
        assertEquals("region", regionInputAfter(empty, "region").screenToken)
    }

    @Test fun askScreenLongPressOpensTheTargetOnlyWhenConfirmed() {
        val confirm = regionCaptureFinish(fromAskScreen = true, confirmed = true, cardOpen = false, inputOpen = false)
        assertEquals(RegionCaptureAttach.OpenTarget, confirm.attach)
        assertTrue(confirm.reopenInput)
        val cancel = regionCaptureFinish(fromAskScreen = true, confirmed = false, cardOpen = false, inputOpen = false)
        assertEquals(RegionCaptureAttach.None, cancel.attach)
        assertFalse(cancel.reopenInput)
        val cameraConfirm = regionCaptureFinish(fromAskScreen = false, confirmed = true, cardOpen = true, inputOpen = true)
        assertEquals(RegionCaptureAttach.StageOnCard, cameraConfirm.attach)
        assertTrue(cameraConfirm.reopenInput)
        val cameraCancel = regionCaptureFinish(fromAskScreen = false, confirmed = false, cardOpen = true, inputOpen = true)
        assertEquals(RegionCaptureAttach.RestoreCard, cameraCancel.attach)
        assertTrue(cameraCancel.reopenInput)
        val cameraClosed = regionCaptureFinish(fromAskScreen = false, confirmed = true, cardOpen = false, inputOpen = false)
        assertEquals(RegionCaptureAttach.StageOnCard, cameraClosed.attach)
        assertFalse(cameraClosed.reopenInput)
    }

    @Test fun onlyTheAskScreenSlotAcceptsARegionLongPress() {
        assertTrue(ArcItem.Slot(LaunchSlot(LaunchEntry.AskScreen), "问这一屏").isAskScreen())
        assertFalse(ArcItem.Slot(LaunchSlot(LaunchEntry.Type), "打字").isAskScreen())
        assertFalse(ArcItem.Slot(LaunchSlot(LaunchEntry.Talk), "说话").isAskScreen())
        assertFalse(ArcItem.Hide.isAskScreen())
        assertFalse(ArcItem.Status(CapsuleKind.Running, "订票").isAskScreen())
    }

    @Test fun chineseLabelIsShiftedInsideTheSelection() {
        val map = FrameMap.of(200, 400, 200, 400)
        var flow = RegionFlow(
            stage = RegionStage.Editing,
            model = EditorModel(200, 400, selection = PxRect(0, 0, 100, 50)),
            tool = RegionTool.Text,
            labelPx = 20,
            hintConsumed = true,
        )
        flow = flow.pointerDown(map, 90f, 40f, 12f)
        flow = flow.pointerUp(map)
        assertEquals(0, flow.model.editing)
        assertEquals("", (flow.model.marks.single() as RegionMark.Label).text)
        flow = flow.typeText("汉字")
        val label = flow.model.marks.single() as RegionMark.Label
        assertEquals("汉字", label.text)
        assertTrue(PxRect(0, 0, 100, 50).contains(label.bounds))
        assertTrue(label.bounds.r <= 100 && label.bounds.b <= 50)
        assertEquals(1, flow.history.size)
        flow = flow.finishTyping()
        assertNull(flow.model.editing)
        assertEquals("汉字", (flow.model.marks.single() as RegionMark.Label).text)
        var blank = flow.undo().pointerDown(map, 40f, 20f, 12f).pointerUp(map)
        assertEquals("", (blank.model.marks.single() as RegionMark.Label).text)
        blank = blank.pointerDown(map, 90f, 45f, 12f).pointerUp(map)
        assertTrue(blank.model.marks.isEmpty())
        assertTrue(blank.history.isEmpty())
    }

    @Test fun mosaicPreviewMatchesTheBlockAverageWhileDragging() {
        val map = FrameMap.of(48, 48, 48, 48)
        var flow = RegionFlow(
            stage = RegionStage.Editing,
            tool = RegionTool.Mosaic,
            model = EditorModel(48, 48, selection = PxRect(0, 0, 48, 48)),
            hintConsumed = true,
        )
        flow = flow.pointerDown(map, 8f, 10f, 8f)
        flow = flow.pointerMove(map, 28f, 16f)
        val preview = flow.previewMosaic()
        assertNotNull(preview)
        assertTrue(flow.model.marks.isEmpty())
        val width = 48
        val height = 48
        val pixels = IntArray(width * height) { index -> if (index % 2 == 0) 0xFFFF0000.toInt() else 0xFF0000FF.toInt() }
        val direct = mosaicStrokePixels(pixels, width, height, preview!!.points, preview.radius)
        val patch = mosaicPatch(pixels, width, height, preview.points, preview.radius)
        assertNotNull(patch)
        val via = pixels.copyOf()
        val area = patch!!.first
        for (row in 0 until area.height) {
            System.arraycopy(patch.second, row * area.width, via, (area.t + row) * width + area.l, area.width)
        }
        assertTrue(direct.contentEquals(via))
        assertFalse(direct.contentEquals(pixels))
        assertEquals(pixels[0], direct[0])
        flow = flow.pointerUp(map)
        assertNull(flow.previewMosaic())
        val stroke = flow.model.marks.single() as RegionMark.Mosaic
        val baked = mosaicStrokePixels(pixels, width, height, stroke.points, stroke.radius)
        assertTrue(baked.contentEquals(direct))
    }

    @Test fun textHandlesScaleWrapClipAndMoveWithoutBakingChrome() {
        val map = FrameMap.of(200, 400, 200, 400)
        val text = "一二三四五六七八"
        val original = RegionMark.Label(text, PxRect(30, 50, 110, 130), fontPx = 20f)
        var flow = RegionFlow(
            stage = RegionStage.Editing,
            tool = RegionTool.Text,
            model = EditorModel(
                200, 400,
                selection = PxRect(0, 0, 180, 180),
                marks = listOf(original),
                selected = 0,
            ),
            hintConsumed = true,
        )
        val beforeLines = layoutLabel(original).map { it.text }
        assertTrue(beforeLines.size > 1)
        val bodyX = 70f
        val bodyY = 90f
        assertEquals(BoxHandle.Body, hitLabel(original, map, bodyX, bodyY, 16f))
        flow = flow.pointerDown(map, bodyX, bodyY, 16f)
        assertEquals(BoxHandle.Body, flow.model.drag?.handle)
        flow = flow.pointerMove(map, bodyX + 28f, bodyY + 20f)
        flow = flow.pointerUp(map)
        assertEquals(original, flow.model.marks.single())
        assertTrue(flow.history.isEmpty())

        val grip = labelGrip(map.viewRectOf(original.bounds), 16f)
        assertEquals(BoxHandle.Move, hitLabel(original, map, grip.first, grip.second, 16f))
        flow = flow.pointerDown(map, grip.first, grip.second, 16f)
        assertEquals(BoxHandle.Move, flow.model.drag?.handle)
        flow = flow.pointerMove(map, grip.first + 24f, grip.second + 16f)
        flow = flow.pointerUp(map)
        val moved = flow.model.marks.single() as RegionMark.Label
        assertTrue(moved.bounds.l > original.bounds.l)
        assertEquals(original.fontPx, moved.fontPx, 0.01f)
        assertEquals(original.bounds.width, moved.bounds.width)
        assertEquals(original.bounds.height, moved.bounds.height)
        assertEquals(1, flow.history.size)

        val midX = moved.bounds.r.toFloat()
        val midY = (moved.bounds.t + moved.bounds.b) / 2f
        assertEquals(BoxHandle.E, hitLabel(moved, map, midX, midY, 12f))
        flow = flow.pointerDown(map, midX, midY, 12f)
        flow = flow.pointerMove(map, midX - 24f, midY)
        flow = flow.pointerUp(map)
        val narrower = flow.model.marks.single() as RegionMark.Label
        assertTrue(narrower.bounds.width < moved.bounds.width)
        assertEquals(moved.bounds.height, narrower.bounds.height)
        assertEquals(moved.fontPx, narrower.fontPx, 0.01f)
        assertTrue(layoutLabel(narrower).size >= layoutLabel(moved).size)
        assertEquals(1, flow.history.size)

        val topX = (narrower.bounds.l + narrower.bounds.r) / 2f
        val topY = narrower.bounds.t.toFloat()
        assertEquals(BoxHandle.N, hitLabel(narrower, map, topX, topY, 12f))
        flow = flow.pointerDown(map, topX, topY, 12f)
        flow = flow.pointerMove(map, topX, topY + 36f)
        flow = flow.pointerUp(map)
        val shorter = flow.model.marks.single() as RegionMark.Label
        assertTrue(shorter.bounds.height < narrower.bounds.height)
        assertEquals(narrower.bounds.width, shorter.bounds.width)
        assertEquals(narrower.fontPx, shorter.fontPx, 0.01f)
        val wrapped = wrapText(shorter.text, shorter.fontPx, shorter.bounds.width.toFloat())
        val visible = layoutLabel(shorter)
        assertTrue(wrapped.size > visible.size)
        assertTrue(visible.all { it.baseline - shorter.fontPx * 0.85f < shorter.bounds.b })
        assertEquals(layoutLabel(shorter), layoutLabel(shorter.text, shorter.fontPx, shorter.bounds))
        assertEquals(1, flow.history.size)

        val cornerX = shorter.bounds.r.toFloat()
        val cornerY = shorter.bounds.b.toFloat()
        flow = flow.pointerDown(map, cornerX, cornerY, 12f)
        assertEquals(BoxHandle.SE, flow.model.drag?.handle)
        flow = flow.pointerMove(map, cornerX + 36f, cornerY + 36f)
        flow = flow.pointerUp(map)
        val scaled = flow.model.marks.single() as RegionMark.Label
        assertTrue(scaled.fontPx > shorter.fontPx + 1f)
        assertTrue(scaled.bounds.width > shorter.bounds.width)
        assertTrue(scaled.bounds.height > shorter.bounds.height)
        val scale = scaled.fontPx / shorter.fontPx
        val grown = PxRect(
            shorter.bounds.l,
            shorter.bounds.t,
            shorter.bounds.l + kotlin.math.round(shorter.bounds.width * scale).toInt(),
            shorter.bounds.t + kotlin.math.round(shorter.bounds.height * scale).toInt(),
        )
        assertEquals(
            layoutLabel(shorter.text, shorter.fontPx, shorter.bounds).map { it.text },
            layoutLabel(shorter.text, shorter.fontPx * scale, grown).map { it.text },
        )
        assertEquals(listOf(scaled), flow.exportMarks())
        assertTrue(flow.exportMarks().none { it !is RegionMark.Label })
        flow = flow.undo()
        assertEquals(original, flow.model.marks.single())
        assertTrue(flow.history.isEmpty())
    }

    @Test fun textOutsideTheCropOrUnderMosaicIsDroppedAndCoordinatesAreCropLocal() {
        val crop = PxRect(0, 80, 400, 400)
        val spans = listOf(
            RegionSpan("选区内", PxRect(0, 100, 200, 180)),
            RegionSpan("整屏机密", PxRect(800, 100, 980, 180)),
            RegionSpan("跨界", PxRect(390, 120, 450, 160)),
            RegionSpan("中心在里", PxRect(120, 70, 180, 110)),
            RegionSpan("密码1234", PxRect(10, 100, 80, 140), secret = true),
            RegionSpan("支付成功 38元", PxRect(0, 200, 300, 280)),
            RegionSpan("支付成功", PxRect(10, 210, 120, 250)),
            RegionSpan("38元", PxRect(140, 210, 220, 250)),
            RegionSpan("认出来的", PxRect(20, 300, 80, 340), fromOcr = true),
        )
        val keptOnly = RegionText.apply(spans, emptyList(), crop)
        assertEquals(listOf("选区内", "支付成功", "38元", "认出来的"), keptOnly.first.map { it.text })
        assertFalse(keptOnly.first.any { it.text.contains("整屏") || it.text.contains("密码") || it.text.contains("跨界") })
        val inside = keptOnly.first.first { it.text == "选区内" }
        assertEquals(normalize(100, crop.width), inside.x)
        assertEquals(normalize(60, crop.height), inside.y)
        assertNotEquals(normalize(100, 1000), inside.x)
        assertNotEquals(normalize(140, 2000), inside.y)
        assertTrue(keptOnly.second)

        val covered = RegionText.apply(spans, listOf(RegionMark.Mosaic(listOf(110f to 220f), radius = 160f)), crop)
        assertFalse(covered.first.any { it.text == "选区内" || it.text == "支付成功" || it.text == "38元" || it.text == "认出来的" })
        assertFalse(covered.first.any { it.text.contains("支付成功 38") })
        assertFalse(covered.second)

        val noted = RegionText.apply(
            spans,
            listOf(
                RegionMark.Mosaic(listOf(110f to 220f), radius = 160f),
                RegionMark.Label("补一句", PxRect(240, 100, 320, 140)),
            ),
            crop,
        )
        assertEquals(listOf("补一句"), noted.first.map { it.text })
        assertFalse(noted.second)

        val boxed = RegionText.apply(spans, listOf(RegionMark.Box(PxRect(0, 90, 220, 360))), crop)
        assertEquals(keptOnly.first.map { it.text }, boxed.first.map { it.text })
        val smeared = RegionText.apply(
            spans,
            listOf(RegionMark.Smear(listOf(10f to 140f, 180f to 140f), radius = 16f)),
            crop,
        )
        assertFalse(smeared.first.any { it.text == "选区内" })
        assertTrue(smeared.first.any { it.text == "支付成功" })
        assertFalse(smeared.first.any { it.text.contains("整屏") || it.text.contains("密码") })
    }

    // emoji 占两个单元:切点落在它中间时不留半个(发给模型的是问号),退一格
    @Test fun aLongLineIsNotCutInsideAnEmoji() {
        val spans = listOf(
            RegionSpan("字".repeat(199) + "🎉后面还有", PxRect(0, 100, 900, 180)),
            RegionSpan("词".repeat(199) + "😂后面还有", PxRect(0, 300, 900, 380), fromOcr = true),
        )
        val (lines, _) = RegionText.apply(spans, emptyList(), PxRect(0, 0, 1000, 400))
        assertEquals(listOf("字".repeat(199) + "…", "词".repeat(199) + "…"), lines.map { it.text })
    }

    @Test fun treeSpansUseScreenSpaceAndOcrSpansUseBitmapSpace() {
        val elements = listOf(
            element("左边", listOf(0, 0, 499, 50)),
            element("右边整屏", listOf(900, 0, 999, 50)),
        )
        val ocr = listOf(VisibleTextLine("图里的字", listOf(0, 0, 100, 40)))
        val spans = spansOf(elements, screenW = 1080, screenH = 2400, ocr, bitmapW = 1440, bitmapH = 3200)
        val left = spans.first { it.text == "左边" }.bounds
        val right = spans.first { it.text == "右边整屏" }.bounds
        val recognized = spans.first { it.text == "图里的字" }
        assertTrue(recognized.fromOcr)
        assertTrue(left.r < 800)
        assertTrue(right.l > 1200)
        val (lines, _) = RegionText.apply(spans, emptyList(), PxRect(0, 0, 730, 170))
        assertTrue(lines.any { it.text == "左边" })
        assertTrue(lines.any { it.text == "图里的字" })
        assertFalse(lines.any { it.text == "右边整屏" })
    }

    @Test fun smearCoversOnlyPixelsUnderTheStroke() {
        val sw = 8
        val sh = 8
        val smearSrc = IntArray(sw * sh) { 0xFF00FF00.toInt() }
        val stroke = listOf(3f to 3f, 5f to 3f)
        val smeared = smearPixels(smearSrc, sw, sh, stroke, radius = 1f, SMEAR_INK)
        assertEquals(SMEAR_INK, smeared[3 * sw + 4])
        assertEquals(0xFF00FF00.toInt(), smeared[0])
        assertEquals(0xFF00FF00.toInt(), smeared[7 * sw + 7])
        assertTrue(strokeHits(PxRect(4, 3, 5, 4), stroke, radius = 1f))
        assertFalse(strokeHits(PxRect(0, 0, 1, 1), stroke, radius = 1f))
    }

    @Test fun aLongFastMosaicSegmentCoversPixelsAlongItsWholeLine() {
        // 一次移动事件里划过 1000 像素,两点之间离线 2 像素的格子仍在半径 3 以内
        val stroke = listOf(0f to 0f, 1000f to 0f)
        assertTrue(strokeHits(PxRect(7, 2, 8, 3), stroke, radius = 3f))
        assertFalse(strokeHits(PxRect(7, 4, 8, 5), stroke, radius = 3f))

        val width = 1001
        val height = 8
        val pixels = IntArray(width * height) { index -> if (index % 2 == 0) 0xFFFF0000.toInt() else 0xFF0000FF.toInt() }
        val painted = mosaicStrokePixels(pixels, width, height, stroke, radius = 3f)
        assertNotEquals(pixels[2 * width + 7], painted[2 * width + 7])

        val spans = listOf(RegionSpan("12", PxRect(7, 2, 9, 3)))
        val (lines, _) = RegionText.apply(spans, listOf(RegionMark.Mosaic(stroke, 3f)), PxRect(0, 0, width, height))
        assertTrue(lines.isEmpty())
    }

    @Test fun dimLeavesTheStatusBarAndTheSelectionUndimmed() {
        val full = dimBands(100f, 200f, insetTop = 20f, hole = null)
        assertEquals(listOf(DimBand(0f, 20f, 100f, 200f)), full)

        val hole = ViewRect(30f, 40f, 70f, 120f)
        val bands = dimBands(100f, 200f, insetTop = 20f, hole = hole)
        assertEquals(
            listOf(
                DimBand(0f, 20f, 100f, 40f),
                DimBand(0f, 40f, 30f, 120f),
                DimBand(70f, 40f, 100f, 120f),
                DimBand(0f, 120f, 100f, 200f),
            ),
            bands,
        )
        assertTrue(bands.none { it.t < 20f })
        assertFalse(bands.any { 50f in it.l..it.r && 80f in it.t..it.b })
    }

    @Test fun normRoundTripStaysOnTheSamePixelBand() {
        val size = 1080
        val px = 540
        val back = normToPx(com.wangzan101.mika.core.screen.uistate.normalize(px, size), size)
        assertTrue(kotlin.math.abs(back - px) <= 1)
        assertEquals(size, normToPx(999, size))
        assertEquals(0, normToPx(0, size))
    }

    @Test fun labelGripAboveTheCropStillStartsAMove() {
        val map = FrameMap.of(200, 400, 200, 400)
        val selection = PxRect(0, 100, 180, 280)
        val atTop = RegionMark.Label("标签", PxRect(30, 100, 110, 160), fontPx = 20f)
        var flow = RegionFlow(
            stage = RegionStage.Editing,
            tool = RegionTool.Text,
            model = EditorModel(200, 400, selection = selection, marks = listOf(atTop), selected = 0),
            hintConsumed = true,
        )
        // 框贴着选区顶边,把手画在选区外面
        val grip = labelGrip(map.viewRectOf(atTop.bounds), 16f)
        assertTrue(grip.second < map.viewRectOf(selection).t)
        assertEquals(BoxHandle.Move, hitLabel(atTop, map, grip.first, grip.second, 16f))
        flow = flow.pointerDown(map, grip.first, grip.second, 16f)
        assertEquals(BoxHandle.Move, flow.model.drag?.handle)
        assertEquals(0, flow.model.selected)
        flow = flow.pointerMove(map, grip.first, grip.second + 40f)
        flow = flow.pointerUp(map)
        assertEquals(140, (flow.model.marks.single() as RegionMark.Label).bounds.t)
    }

    @Test fun draggingTheLabelGripCanReachTheTopOfTheCrop() {
        val map = FrameMap.of(200, 400, 200, 400)
        val selection = PxRect(0, 100, 180, 280)
        val lower = RegionMark.Label("标签", PxRect(30, 150, 110, 210), fontPx = 20f)
        var moving = RegionFlow(
            stage = RegionStage.Editing,
            tool = RegionTool.Text,
            model = EditorModel(200, 400, selection = selection, marks = listOf(lower), selected = 0),
            hintConsumed = true,
        )
        val lowGrip = labelGrip(map.viewRectOf(lower.bounds), 16f)
        moving = moving.pointerDown(map, lowGrip.first, lowGrip.second, 16f)
        moving = moving.pointerMove(map, lowGrip.first, lowGrip.second - 80f)
        moving = moving.pointerUp(map)
        val moved = moving.model.marks.single() as RegionMark.Label
        assertEquals(100, moved.bounds.t)
        assertEquals(lower.bounds.height, moved.bounds.height)
    }

    private fun element(name: String, bounds: List<Int>, secret: Boolean = false) = UiElement(
        ref = name, role = "text", name = name, centerX = 0, centerY = 0, bounds = bounds,
        resourceId = null, clickable = false, editable = false, scrollable = false, secret = secret,
    )
}

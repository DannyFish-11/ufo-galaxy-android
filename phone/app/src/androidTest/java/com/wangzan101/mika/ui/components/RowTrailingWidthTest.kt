package com.wangzan101.mika.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 行尾的值占多宽:标题要得少时,值要多宽给多宽(「关于 Mika」旁边的「0.1.62 可更新」一个字都不省);
 * 标题和值都长、一行放不下时,值退到比例上限,标题拿剩下的。
 */
@RunWith(AndroidJUnit4::class)
class RowTrailingWidthTest {
    @get:Rule val compose = createComposeRule()

    private val value = "0.1.62 可更新"

    private fun row(title: String) {
        compose.setContent {
            MikaTheme {
                Column(Modifier.width(360.dp)) {
                    ListRow(null, title, modifier = Modifier.testTag("row")) {
                        RowValue(value, modifier = Modifier.testTag("value"))
                        RowChevron()
                    }
                    // 同样字号单独量一次:放得下时行里的值应当和它一样宽
                    Text(value, Modifier.testTag("ruler"), style = MikaType.Value, maxLines = 1)
                }
            }
        }
    }

    private fun width(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { (it.right - it.left).value }

    @Test
    fun shortTitleLeavesTheValueAllTheRoomItNeeds() {
        row("关于 Galaxy")
        assertEquals("「$value」应该一个字都不省", width("ruler"), width("value"), 1f)
    }

    @Test
    fun longTitleAndLongValueEachGiveWay() {
        val title = "这是一个很长很长的设置项标题,长到一行放不下"
        row(title)
        val rowWidth = width("row")
        val titleWidth = compose.onNodeWithText(title).getUnclippedBoundsInRoot().let { (it.right - it.left).value }
        assertTrue("值不该占到半行以上:${width("value")} / $rowWidth", width("value") <= rowWidth * 0.52f)
        assertTrue("标题不该被挤没:$titleWidth / $rowWidth", titleWidth >= rowWidth * 0.4f)
    }
}

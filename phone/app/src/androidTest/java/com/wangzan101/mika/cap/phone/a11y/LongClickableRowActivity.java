package com.wangzan101.mika.cap.phone.a11y;

import android.app.Activity;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 两行只能长按的列表项:自己没有文字,文字在子节点上(按住才出菜单的列表行都是这样)。 */
public class LongClickableRowActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (String text : new String[] {"第一行", "第二行"}) {
            LinearLayout row = new LinearLayout(this);
            row.setLongClickable(true);
            row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 240));
            TextView label = new TextView(this);
            label.setText(text);
            label.setTextSize(36);
            row.addView(label);
            list.addView(row);
        }
        setContentView(list);
    }
}

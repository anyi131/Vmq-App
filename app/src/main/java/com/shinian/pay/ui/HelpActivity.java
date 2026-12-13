package com.shinian.pay.ui;

import android.os.Bundle;
import android.view.View;
import androidx.appcompat.app.AppCompatActivity;
import com.shinian.pay.R;

public class HelpActivity extends AppCompatActivity {

    
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
		
		// 统一界面样式（沉浸状态栏 + 隐藏标题栏）
		UiKit.applyImmersive(this);

		setContentView(R.layout.activity_help);
        // v3.6：安全区处理
        Insets.apply(this, findViewById(R.id.root_help));

		// 页面进入动效
		UiKit.enterAnimation(findViewById(R.id.root_help));
		
		// 设置返回按钮点击事件
		View btnBack = findViewById(R.id.btn_back);
		if (btnBack != null) {
			btnBack.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					finish(); // 返回上一层
				}
			});
		}
    }
    
}

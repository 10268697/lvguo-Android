package ink.pengfei.lvguo.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import ink.pengfei.lvguo.core.CoreBridge
import top.yukonga.miuix.kmp.theme.MiuixTheme

class StartupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val coreInfo = try {
            CoreBridge.init(applicationContext)
            "Core ${CoreBridge.version()} / ${CoreBridge.target()}"
        } catch (e: Throwable) {
            "Core 初始化失败: ${e.message}"
        }
        setContent {
            MiuixTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MiuixTheme.colorScheme.background),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = "Kotlin + Compose + miuix 0.9.5-rc06 骨架已跑通\n$coreInfo",
                        style = TextStyle(color = MiuixTheme.colorScheme.onBackground),
                    )
                }
            }
        }
    }
}

package dev.hypervivopods.panel.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hypervivopods.panel.BuildConfig
import top.yukonga.miuix.kmp.basic.BasicComponent
import dev.hypervivopods.panel.ui.components.AppearanceCard

@Composable
fun AboutPage(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 12.dp,
            start = 12.dp,
            end = 12.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            AppearanceCard {
                BasicComponent(
                    title = "HyperVivoPods",
                    summary = BuildConfig.VERSION_NAME,
                )
                BasicComponent(
                    title = "简介",
                    summary = "在 Xiaomi HyperOS 上为 vivo / iQOO TWS 耳机提供系统级集成：电量、降噪、音效、手势、佩戴检测与连接弹窗。",
                )
                BasicComponent(
                    title = "支持范围",
                    summary = "仅支持 vivo / iQOO TWS 耳机（GAIA over RFCOMM 协议）。",
                )
            }
        }
    }
}

# PocketPilot keeps everything by default; this file only documents the release build.
# core 模块是纯 Kotlin，没有反射/序列化框架，因此不需要额外的 keep 规则。
-dontwarn org.jetbrains.annotations.**

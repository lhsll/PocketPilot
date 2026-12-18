plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

/*
 * core 是纯 JVM 模块：不依赖 Android SDK、不依赖第三方库。
 * 这样 CI/本地都可以用 kotlinc 直接编译与跑测试：
 *     ./scripts/run-core-tests.sh
 */
tasks.register<JavaExec>("runCoreTests") {
    group = "verification"
    description = "运行不依赖 Android 的 core 测试套件"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("dev.pocketpilot.core.TestMainKt")
}

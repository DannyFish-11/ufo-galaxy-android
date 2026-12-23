package com.wangzan101.mika.core.cap.sandbox

/**
 * 运行环境里装的包,大致几类:Python 与 Node 运行环境(连同 pip、npm 等打包工具);处理文档和图片的包
 * (技能脚本清单里 `apk:` 需要的都在这里,如 PDF 取字用的 py3-pypdf,另有 poppler-utils、py3-pillow 和中文字体);
 * 常用命令行工具(curl、zip、git、jq 等);以及跟随手机时区所需的 tzdata。清单就是下面这份,注释不逐个列。
 * 都在 Alpine 3.22 的 main/community 里,构建时装进自带的运行环境
 * (tools/sandbox/build-runtime.py 的 WANT 与此一致,BundledRuntimeTest 核对)。
 */
val SANDBOX_PACKAGES: List<String> = listOf(
    "python3", "nodejs", "npm", "py3-pillow", "py3-pypdf", "tzdata",
    "py3-pip", "py3-setuptools", "py3-wheel", "py3-packaging",
    "poppler-utils", "font-wqy-zenhei", "fontconfig",
    "curl", "unzip", "zip", "git", "jq",
)

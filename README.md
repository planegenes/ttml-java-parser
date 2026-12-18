# TTML Java Parser

将 TTML 歌词解析为 Java 模型，并导出多种歌词文本格式。移植自 [ttml-cpp-qt-parser](https://github.com/planegenes/ttml-cpp-qt-parser)。

- Java 17 或更高版本，源码编码 UTF-8。
- 仅使用 JDK API，无第三方运行时依赖，不需要 Maven 或 Gradle。
- 通过 Git submodule 分发源码，与使用方项目一起编译。
- 包名：`io.github.planegenes.lyric`。

## 支持范围

| 格式 | 解析 | 导出 | 返回内容 |
|---|---|---|---|
| TTML | 支持 | 支持 | TTML 文本 |
| AMLL | 通过 TTML 入口 | 支持 | AMLL 约定的 TTML 文本 |
| TXT | — | 支持 | 原文各行文本 |
| LRC | — | 支持 | 原文，可选择加入翻译或音译副行 |
| QRC | — | 支持 | 原文、翻译、音译三份文本 |
| YRC | — | 支持 | 原文与翻译两份文本 |
| LYS | — | 支持 | 原文与翻译两份文本 |
| SPL | — | 支持 | 含逐字时间与附加译文的文本 |
| ASS | — | 支持 | 字幕头部、样式与卡拉 OK 事件 |
| KRC | — | 支持 | 明文 KRC，含 Base64 语言信息 |

KRC 输出是明文，未进行二进制压缩或加密。该库面向歌词场景，支持逐字时间、背景人声、翻译、音译、演唱者、分段、元数据和 ruby 注音；它不是完整的 W3C TTML 布局或样式实现。未知结构与样式不保证保留，导出会规范化输入。

## 源码接入

在使用方仓库中执行：

```powershell
# 请在 PowerShell 中运行
 git submodule add https://github.com/planegenes/ttml-java-parser.git third_party/ttml-java-parser
 git submodule update --init --recursive
```

将 `third_party/ttml-java-parser/src` 加为源码根目录，只编译该目录内的 Java 文件；`test` 与 `samples` 不需要加入应用。父仓库记录的 submodule commit 用于锁定版本。其他人克隆父仓库时需初始化 submodule，CI 也一样。

## 使用示例

```java
import io.github.planegenes.lyric.AssOptions;
import io.github.planegenes.lyric.LyricObject;
import io.github.planegenes.lyric.LyricParseException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

String input = Files.readString(Path.of("input.ttml"), StandardCharsets.UTF_8);

try {
    // 直接解析，保留输入中的文本节点。
    LyricObject lyric = LyricObject.fromTtml(input);

    String ttml = lyric.toTtml();
    String amll = lyric.toAmll();
    String txt = lyric.toTxt();
    String lrc = lyric.toLrc("");
    String withRoma = lyric.toLrc("x-roman:" + lyric.preferredTransliterationLang());

    LyricObject.QrcOutput qrc = lyric.toQrc("en", "zh-Latn-pinyin");
    String originalQrc = qrc.original();
    String translated = qrc.translation();
    String romanized = qrc.roma();

    LyricObject.DualOutput yrc = lyric.toYrc("en");
    LyricObject.DualOutput lys = lyric.toLys("en");
    String spl = lyric.toSpl();
    String ass = lyric.toAss(new AssOptions(1920, 1080));
    String krc = lyric.toKrc("en", "zh-Latn-pinyin");

    Files.writeString(Path.of("output.ttml"), ttml, StandardCharsets.UTF_8);
} catch (LyricParseException e) {
    System.err.println(e.getStatus() + ": " + e.getMessage());
}
```

语言参数是输入文件中的语言标签，示例中的 `en` 和 `zh-Latn-pinyin` 需要按实际数据替换。可通过 `getTransLangs()` / `getRomaLangs()` 查询，或使用 `preferredTranslationLang()` / `preferredTransliterationLang()` 选择默认语言。副语言不存在时，对应输出为空。

`parse(input)` 提供先压缩、再解析的便捷入口。压缩会删除换行与缩进，并可能通过解析再导出重建文档；需要保留文本空白时使用 `fromTtml(input)`。导出方法返回文本，文件 IO 由调用方负责。

模型实例可变，不保证线程安全。时间内部以毫秒表示；当前保留部分 C++ 实现的兼容行为，例如单个小数位的时间 `0.5` 按 5 毫秒解析。

## 测试

测试代码位于 `test/`，使用零依赖的 `TestRunner`。数据通过文件 IO 读取：

```text
samples/input/       输入 TTML
samples/expected/    参考输出，按输入主名与格式后缀对应
samples/actual/      本次测试输出，不纳入 Git
```

参考命名和比较规则见 [samples/README.md](samples/README.md)。翻译副文件使用 QQ 音乐翻译参考 `.translrc`；AMLL 使用 `.amll` 后缀；SPL 和 LYS 分别比较。ASS 比较会归一化屏幕分辨率及部分编辑器保存差异。现有一份真实输入与 13 份参考，最近一次 Windows 验证结果为 `39 passed, 0 failed, 0 todo`，不代表完整格式或 Android 平台覆盖。

请在仓库根目录的 PowerShell 中运行以下命令：

```powershell
# 编译库与测试，随后执行文件 IO 回归测试
& "$env:JAVA_HOME\bin\javac" --release 17 -encoding UTF-8 -d build (Get-ChildItem src -Recurse -Filter *.java).FullName
if ($LASTEXITCODE -ne 0) { throw "库编译失败" }
& "$env:JAVA_HOME\bin\javac" --release 17 -encoding UTF-8 -cp build -d build-test (Get-ChildItem test -Recurse -Filter *.java).FullName
if ($LASTEXITCODE -ne 0) { throw "测试编译失败" }
& "$env:JAVA_HOME\bin\java" '-Dstdout.encoding=UTF-8' -cp 'build;build-test' io.github.planegenes.lyric.TestRunner samples
```

也可在 Git Bash 中使用已有的 `scripts/build.sh`、`scripts/test.sh`；`scripts/package.sh` 可选生成 JAR。

## 许可与来源

本项目采用 **LGPL-3.0-or-later**，保留 C++ 上游版权声明。许可证见 [LICENSE](LICENSE)。第三方歌词样本的来源见 [samples/SOURCES.md](samples/SOURCES.md)，歌词内容的权利归原权利人。

相对 C++ 参考实现，本移植修正了分段行数溢出、部分空节点处理、`lyricOffset` 输出，以及 KRC 语言 JSON 的拼装和音译索引；ASS 分辨率改为显式参数。当前支持 TTML 输入，其他格式的逆向解析尚未移植。

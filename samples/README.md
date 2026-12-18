# 文件 IO 回归测试

`input/` 放置 TTML 输入，`expected/` 放置参考输出，`actual/` 保存本次生成结果（不入库）。支持多份输入和子目录，三个目录按相同相对主名对应。

例如 `input/apple/song.ttml` 对应 `expected/apple/song.qrc` 和 `actual/apple/song.qrc`。

## 输出映射

| 后缀 | 内容 | API |
|---|---|---|
| `.ttml` | TTML | `toTtml()` |
| `.amll` | AMLL | `toAmll()` |
| `.txt` | 原文文本 | `toTxt()` |
| `.lrc` | 原文 LRC，含背景副行 | `toLrc("")` |
| `.withroma.lrc` | 原文与音译副行 | `toLrc("x-roman:<lang>")` |
| `.qrc` | QRC 原文 | `toQrc(ts, roma).original()` |
| `.translrc` | QQ 音乐翻译输出 | `toQrc(ts, roma).translation()` |
| `.romaqrc` | QQ 音乐音译输出 | `toQrc(ts, roma).roma()` |
| `.yrc` | YRC 原文 | `toYrc(lang).original()` |
| `.lys` | LYS 原文，`[property]字(begin,dur)` | `toLys(lang).original()` |
| `.spl` | SPL，`[time]<time>字[end]` | `toSpl()` |
| `.krc` | 明文 KRC，语言信息为 Base64 | `toKrc("en", roma)` |
| `.ass` | ASS 字幕 | `toAss()` |

映射在 `test/ReferenceFormat.java` 登记。当前 KRC 参考采用英文翻译和 `zh-Latn-pinyin` 音译；其他默认语言按输入中的语言列表选择。

翻译副输出统一使用 QQ 音乐翻译参考 `.translrc`，不可回退到原文 `.lrc`。`.withroma.lrc` 也不可匹配为 `.lrc`。反向识别文件时采用最长后缀优先。

## 比较规则

- 已实现格式有参考文件时进行比较；无参考时仅写出实际结果。
- 参考格式尚未实现时记为 `todo`；无法映射或没有对应输入的参考文件记为失败。
- 文本比较先剥离 UTF-8 BOM、统一 CRLF 为 LF，再去掉首尾空白。
- ASS 额外归一化 PlayRes、颜色表示、部分编辑器私有字段与行尾空白。
- TTML 另检查重复导出一致，以及重新解析后导出一致。
- 空输入或含 `TODO` 的占位输入跳过。
- 文件名含 `.invalid-format.`、`.invalid-structure.`、`.invalid-time.` 时，断言对应解析错误。

运行方式见根目录 README。修改参考前应独立核对结果；测试不会覆盖 `expected/`。样本来源见 [SOURCES.md](SOURCES.md)。

可在 PowerShell 中使用 Git 查看某份结果（退出码 1 表示存在差异）：

```powershell
git diff --no-index --ignore-cr-at-eol samples/expected/song.krc samples/actual/song.krc
```

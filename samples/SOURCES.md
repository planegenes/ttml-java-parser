# 测试样本来源

目录结构与命名约定见 [README.md](README.md)。

| 文件 | 来源（固定 commit） | 内容概要 |
|---|---|---|
| `input/20-apple-raw-7ggA3MIA.ttml` | <https://github.com/planegenes/amll-ttml-db-raw-data/raw/e89724f6aa86632084588abdd8217064b002e140/raw-lyrics/1775924694714-68000793-7ggA3MIA.ttml> | Apple Music 原始词稿（已压缩为单行）：93 KB、33 行 `<p>`、8 段 `<div>`、12 个翻译语种、1 个音译语种、61 条 `amll:meta`、含 `x-bg` 背景行 |

说明：

- 固定 commit `e89724f` 而不是 `main`，避免上游更新导致测试基线漂移；要升级样本请改这一行并重新跑 `bash scripts/test.sh`。
- `expected/20-apple-raw-7ggA3MIA.ttml` 是**首次跑出的结果**（已人工核对 body/head 保真度），先当占位基线；日后拿到 C++ CLI 的权威输出，直接覆盖同名文件即可。
  > 翻译类输出统一对比 QQ 音乐翻译参考 `.translrc`，不可与普通原文 `.lrc` 混用，详见 README.md。
- 歌词样本及参考输出用于回归测试，内容权利归原权利人；本库的 LGPL 声明不改变这些内容的权利归属。
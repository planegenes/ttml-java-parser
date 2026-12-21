// SPDX-License-Identifier: LGPL-3.0-or-later
package io.github.planegenes.lyric;

import java.nio.file.Files;
import java.nio.file.Path;

/** 读取输入并导出所有格式供人工检查，不读取参考输出。 */
public final class ExportSamples {
    private ExportSamples() {}

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args.length > 0 ? args[0] : "samples");
        Path input = root.resolve("input");
        int count = 0;
        try (var paths = Files.walk(input)) {
            for (Path file : paths.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".ttml")).sorted().toList()) {
                String raw = Files.readString(file);
                if (raw.isBlank()) continue;
                LyricObject lyric = LyricObject.parse(raw);
                String stem = ReferenceFormat.stemOf(input.relativize(file).toString());
                for (ReferenceFormat format : ReferenceFormat.ALL) {
                    if (!format.implemented()) continue;
                    Path target = root.resolve("actual").resolve(format.fileName(stem));
                    Files.createDirectories(target.getParent());
                    Files.writeString(target, format.export(lyric) + "\n");
                    System.out.println(target);
                    count++;
                }
            }
        }
        System.out.printf("导出成功：%d 份文件，未进行参考对比。%n", count);
    }
}

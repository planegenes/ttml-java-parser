/*
 * LyricParser (java) - a port of the C++/Qt LyricParser
 * Copyright (C) 2026  ranhengzhang
 * Portions Copyright (C) 2026  the ttml-java-parser contributors
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 */

package io.github.planegenes.lyric;

import java.io.File;

/**
 * 测试入口。
 *
 * <p>用法：{@code java -cp build:build-test io.github.planegenes.lyric.TestRunner [samplesDir]}</p>
 */
public final class TestRunner {

    public static void main(final String[] args) {
        final File samplesDir = new File(args.length > 0 ? args[0] : "samples");

        LyricTimeTest.run();
        FileRoundTripTest.run(samplesDir);

        System.out.println();
        System.out.printf("总计: %d passed, %d failed, %d todo%n", Assert.passed, Assert.failed, Assert.todo);
        if (Assert.failed > 0) {
            System.exit(1);
        }
    }

    private TestRunner() {
    }
}
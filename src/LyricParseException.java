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

/**
 * 替代上游 {@code std::pair<T, Status>} 的错误通道：解析失败时抛出，携带 {@link Status}。
 */
public class LyricParseException extends Exception {

    private static final long serialVersionUID = 1L;

    private final Status status;

    public LyricParseException(Status status) {
        this(status, status.name(), null);
    }

    public LyricParseException(Status status, String message) {
        this(status, message, null);
    }

    public LyricParseException(Status status, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public Status getStatus() {
        return this.status;
    }

    @Override
    public String toString() {
        return "LyricParseException[" + this.status + ": " + getMessage() + "]";
    }
}
package com.delta.common.moderation;

/** Masks and detects configured sensitive words across user-generated text. */
public interface TextModerationService {
    String mask(String text);

    boolean containsSensitiveWord(String text);
}

package io.github.xiaotang.novartc.server.hermes.state;

import java.util.Locale;

/**
 * 模型输出和 Redis 使用相同的小写情绪值，未知值一律回退到中性。
 */
public enum HermesEmotion {
    NEUTRAL, HAPPY, CURIOUS, CONCERNED, CALM;

    private final String wireValue = name().toLowerCase(Locale.ROOT);

    public String wireValue() {
        return wireValue;
    }

    public static HermesEmotion fromWireValue(String value) {
        for (HermesEmotion emotion : values()) {
            if (emotion.wireValue.equals(value)) return emotion;
        }
        return NEUTRAL;
    }
}

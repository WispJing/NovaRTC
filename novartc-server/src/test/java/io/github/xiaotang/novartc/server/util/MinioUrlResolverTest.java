package io.github.xiaotang.novartc.server.util;

import io.github.xiaotang.novartc.server.config.MinioProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MinioUrlResolverTest {
    private MinioProperties properties;
    private MinioUrlResolver resolver;

    @BeforeEach
    void setUp() {
        properties = new MinioProperties();
        properties.setEndpoint("http://minio:9000");
        properties.setUrlPrefix("https://files.example.com/");
        properties.setBucket("novartc");
        resolver = new MinioUrlResolver(properties);
    }

    @Test
    void shouldResolveObjectKeyFromPublicUrl() {
        assertThat(resolver.resolveObjectKey(
                "http://localhost:19000/novartc/file/20260907/a.pdf"))
                .isEqualTo("file/20260907/a.pdf");
        assertThat(resolver.resolveObjectKey("file/20260907/a.pdf"))
                .isEqualTo("file/20260907/a.pdf");
        assertThat(resolver.resolveObjectKey("https://example.com/other/file/a.pdf"))
                .isNull();
    }

    @Test
    void shouldResolveObjectKeyWithPublicPrefix() {
        assertThat(resolver.resolve("avatar/20260907/a.jpg"))
                .isEqualTo("https://files.example.com/novartc/avatar/20260907/a.jpg");
    }

    @Test
    void shouldStoreMessageKeysAndResolveHistoryContent() {
        assertThat(resolver.messageObjectKey("http://localhost:9002/novartc/image/a.png"))
                .isEqualTo("image/a.png");
        assertThat(resolver.messageObjectKey("/novartc/avatar/a.jpg"))
                .isEqualTo("avatar/a.jpg");
        assertThat(resolver.resolveMessageContent(Map.of("imageUrl", "image/a.png", "text", "hello")))
                .isEqualTo(Map.of("imageUrl", "https://files.example.com/novartc/image/a.png", "text", "hello"));
        assertThatThrownBy(() -> resolver.messageObjectKey("http://example.com/other/a.png"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldKeepLegacyAbsoluteUrlDuringMigration() {
        assertThat(resolver.resolve("http://localhost:9000/novartc/avatar/a.jpg"))
                .isEqualTo("http://localhost:9000/novartc/avatar/a.jpg");
    }
}

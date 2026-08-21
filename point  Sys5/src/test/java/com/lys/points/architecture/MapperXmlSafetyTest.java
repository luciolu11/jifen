package com.lys.points.architecture;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Mapper XML 的静态检查。
 * <p>
 * ArchUnit 看不到 XML 里的 SQL，而 SQL 注入恰恰只会出现在 XML 里。
 * 这个测试用最笨的办法——扫文本——补上这段盲区。
 */
class MapperXmlSafetyTest {

    private static final Path MAPPER_DIR = Path.of("src", "main", "resources", "mapper");

    /** {@code ${}} 直接拼接字符串，是 MyBatis 里唯一能造成 SQL 注入的写法。 */
    private static final Pattern STRING_SUBSTITUTION = Pattern.compile("\\$\\{[^}]*}");

    private List<Path> mapperFiles() throws IOException {
        try (Stream<Path> files = Files.list(MAPPER_DIR)) {
            return files.filter(p -> p.toString().endsWith(".xml")).toList();
        }
    }

    @Test
    @DisplayName("Mapper XML 中不出现 ${} 字符串替换")
    void noStringSubstitutionInMapperXml() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path file : mapperFiles()) {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                Matcher matcher = STRING_SUBSTITUTION.matcher(lines.get(i));
                if (matcher.find()) {
                    violations.add("%s:%d  %s".formatted(
                            file.getFileName(), i + 1, lines.get(i).trim()));
                }
            }
        }
        assertThat(violations)
                .as("请改用 #{} 预编译参数；确需拼接标识符时在 Java 侧做白名单校验")
                .isEmpty();
    }

    @Test
    @DisplayName("Mapper XML 目录非空，确保这个检查真的扫到了东西")
    void mapperFilesExist() throws IOException {
        assertThat(mapperFiles()).isNotEmpty();
    }
}

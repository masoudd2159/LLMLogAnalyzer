package masoud.dabbaghi.llmloganalyzer.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class BglGuardRuleCatalogTest {
    @Test
    void parserSuppliesOnlyCanonicalTemplateToGuard() throws Exception {
        String parser = Files.readString(Path.of("src/main/java/masoud/dabbaghi/llmloganalyzer/service/BglParser.java"));
        assertTrue(Pattern.compile("BglTemplateGuard\\.classify\\(\\s*template\\.normalizedMessage\\(\\)\\s*\\)")
                .matcher(parser).find());
        assertFalse(Pattern.compile("BglTemplateGuard\\.classify\\([^;]*dto\\.getMessage", Pattern.DOTALL)
                .matcher(parser).find());
    }

    @Test
    void guardCatalogCoversEveryNamedRuntimeRule() throws Exception {
        String source = Files.readString(Path.of("src/main/java/masoud/dabbaghi/llmloganalyzer/service/BglTemplateGuard.java"));
        Matcher matcher = Pattern.compile("\\\"((?:NORMAL|ANOMALY)_[A-Z0-9_]+)\\\"").matcher(source);
        Set<String> runtimeRules = new HashSet<>();
        while (matcher.find()) runtimeRules.add(matcher.group(1));

        String catalog = new String(BglGuardRuleCatalogTest.class.getResourceAsStream(
                "/thesis/guard_rule_catalog.csv").readAllBytes(), StandardCharsets.UTF_8);
        Set<String> catalogRules = new HashSet<>();
        catalog.lines().skip(1).filter(line -> !line.isBlank()).forEach(line -> {
            String[] fields = line.split(",", -1);
            assertEquals(6, fields.length);
            assertEquals("true", fields[5]);
            catalogRules.add(fields[0]);
        });
        assertFalse(runtimeRules.isEmpty());
        assertTrue(catalogRules.containsAll(runtimeRules), "Catalog misses: " + difference(runtimeRules, catalogRules));
    }

    private Set<String> difference(Set<String> left, Set<String> right) {
        Set<String> result = new HashSet<>(left); result.removeAll(right); return result;
    }
}

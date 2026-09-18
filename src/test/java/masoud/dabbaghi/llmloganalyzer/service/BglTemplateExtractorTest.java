package masoud.dabbaghi.llmloganalyzer.service;

import masoud.dabbaghi.llmloganalyzer.dto.LogBglEntryDto;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BglTemplateExtractorTest {

    @Test
    void sameMessageWithDifferentNodeAndNumbersProducesSameTemplateKey() {
        LogBglEntryDto first = baseDto()
                .setMessage("R02-M1-N0-C:J12-U11 machine check: i-fetch at 0x00004be0");

        LogBglEntryDto second = baseDto()
                .setMessage("R77-M0-N4-C:J18-U01 machine check: i-fetch at 0xABCDEF12");

        BglTemplate firstTemplate = BglTemplateExtractor.extract(first);
        BglTemplate secondTemplate = BglTemplateExtractor.extract(second);

        assertEquals(firstTemplate.templateKey(), secondTemplate.templateKey());
        assertTrue(firstTemplate.normalizedMessage().contains("<NODE>"));
        assertTrue(firstTemplate.normalizedMessage().contains("<HEX>"));
        assertEquals(firstTemplate.modelInput(), secondTemplate.modelInput());
        assertFalse(firstTemplate.modelInput().contains("EXAMPLE_WITHOUT_DATASET_LABEL"));
    }

    @Test
    void correctedAndUncorrectedMessagesDoNotCollapseIntoSameTemplate() {
        LogBglEntryDto corrected = baseDto()
                .setMessage("ddr errors detected and corrected at 0x00001234");

        LogBglEntryDto uncorrected = baseDto()
                .setMessage("uncorrected ECC memory error at 0x00001234");

        assertNotEquals(
                BglTemplateExtractor.extract(corrected).templateKey(),
                BglTemplateExtractor.extract(uncorrected).templateKey()
        );
    }

    @Test
    void datasetLabelAndRawLabeledLineAreExcludedFromModelInput() {
        LogBglEntryDto dto = baseDto()
                .setLabel("SECRET_ANOMALY_LABEL")
                .setMainLog("SECRET_ANOMALY_LABEL raw source line")
                .setMessage("kernel communication ended unexpectedly");

        BglTemplate template = BglTemplateExtractor.extract(dto);

        assertFalse(template.modelInput().contains("SECRET_ANOMALY_LABEL"));
        assertFalse(template.modelInput().contains("raw source line"));
        assertTrue(template.modelInput().contains("kernel communication ended unexpectedly"));
    }

    @Test
    void sameKeyAlwaysImpliesSameInputWithAndWithoutMetadata() {
        LogBglEntryDto first = baseDto().setCategory("RAS").setComponent("KERNEL").setSeverity("INFO")
                .setMessage("node R02-M1-N0-C:J12-U11 value 123");
        LogBglEntryDto second = baseDto().setCategory("OTHER").setComponent("OTHER").setSeverity("FATAL")
                .setMessage("node R77-M0-N4-C:J18-U01 value 999");

        BglTemplate metadataFirst = BglTemplateExtractor.extract(first, true);
        BglTemplate metadataSecond = BglTemplateExtractor.extract(second, true);
        assertNotEquals(metadataFirst.templateKey(), metadataSecond.templateKey());

        BglTemplate messageFirst = BglTemplateExtractor.extract(first, false);
        BglTemplate messageSecond = BglTemplateExtractor.extract(second, false);
        assertEquals(messageFirst.templateKey(), messageSecond.templateKey());
        assertEquals(messageFirst.modelInput(), messageSecond.modelInput());
        assertFalse(messageFirst.modelInput().contains("category="));
        assertFalse(messageFirst.modelInput().contains("component="));
        assertFalse(messageFirst.modelInput().contains("severity="));
    }

    private LogBglEntryDto baseDto() {
        return new LogBglEntryDto()
                .setCategory("KERNEL")
                .setComponent("KERNEL")
                .setSeverity("FATAL")
                .setLabel("-");
    }
}

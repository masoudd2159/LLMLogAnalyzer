package masoud.dabbaghi.llmloganalyzer.evaluation;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.index.CompoundIndex;

import static org.junit.jupiter.api.Assertions.*;

class LogEvaluationIndexTest {
    @Test
    void runAndRecordIndexAreUniquelyIndexedForNewRecords() {
        CompoundIndex index = LogEvaluation.class.getAnnotation(CompoundIndex.class);
        assertNotNull(index);
        assertTrue(index.unique());
        assertEquals("run_record_unique_idx", index.name());
        assertTrue(index.def().contains("runId"));
        assertTrue(index.def().contains("recordIndex"));
        assertTrue(index.partialFilter().contains("recordIndex"));
    }
}

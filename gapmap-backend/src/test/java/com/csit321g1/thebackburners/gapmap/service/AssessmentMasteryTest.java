package com.csit321g1.thebackburners.gapmap.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static com.csit321g1.thebackburners.gapmap.entity.MasteryLevel.*;

import com.csit321g1.thebackburners.gapmap.repository.AttemptRepository;
import org.junit.jupiter.api.Test;

class AssessmentMasteryTest {
  @Test
  void classifiesScoresAtFullPrecision() {
    var analysis = new AnalysisService(mock(AttemptRepository.class), 80, 50);
    assertEquals(STRONG, analysis.classify(100));
    assertEquals(STRONG, analysis.classify(80));
    assertEquals(DEVELOPING, analysis.classify(Math.nextDown(80.0)));
    assertEquals(DEVELOPING, analysis.classify(50));
    assertEquals(NEEDS_PRACTICE, analysis.classify(Math.nextDown(50.0)));
    assertEquals(NEEDS_PRACTICE, analysis.classify(0));
  }
}

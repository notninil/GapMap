package com.csit321g1.thebackburners.gapmap.entity;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;

public enum ConfidenceLevel {
  NOT_SURE,
  FAIRLY_SURE,
  VERY_SURE;

  @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
  public static ConfidenceLevel fromJson(JsonNode value) {
    if (!value.isTextual()) {
      throw new IllegalArgumentException("Confidence must be NOT_SURE, FAIRLY_SURE, or VERY_SURE");
    }
    return valueOf(value.textValue().trim());
  }
}

package com.csit321g1.thebackburners.gapmap.entity;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;

public enum Difficulty {
  EASY,
  MEDIUM,
  HARD;

  @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
  public static Difficulty fromJson(JsonNode value) {
    if (!value.isTextual()) {
      throw new IllegalArgumentException("Difficulty must be EASY, MEDIUM, or HARD");
    }
    return valueOf(value.textValue().trim());
  }
}

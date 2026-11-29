/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.model.validation.internal.validators;

import dev.learning.xapi.model.Score;
import dev.learning.xapi.model.validation.constraints.VaildScore;
import dev.learning.xapi.model.validation.disableable.DisableableValidator;
import jakarta.validation.ConstraintValidatorContext;

/**
 * When both bounds are supplied, min must be less than max. A raw score must be within any supplied
 * bounds, inclusive.
 *
 * @author István Rátkai (Selindek)
 */
public class ScoreValidator extends DisableableValidator<VaildScore, Score> {

  @Override
  public boolean isValidIfEnabled(Score value, ConstraintValidatorContext context) {

    if (value == null) {
      return true;
    }

    final var min = value.getMin();
    final var max = value.getMax();
    final var raw = value.getRaw();

    final boolean validBounds = min == null || max == null || min < max;
    return validBounds
        && (raw == null || ((min == null || min <= raw) && (max == null || raw <= max)));
  }
}

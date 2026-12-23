package com.gymmate.shared.validation;

import com.gymmate.shared.security.InputSanitizationService;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import org.springframework.beans.factory.annotation.Autowired;

public class SafeHtmlValidator implements ConstraintValidator<SafeHtml, String> {

  @Autowired
  private InputSanitizationService sanitizationService;

  private boolean allowBasicFormatting;

  @Override
  public void initialize(SafeHtml constraintAnnotation) {
    this.allowBasicFormatting = constraintAnnotation.allowBasicFormatting();
  }

  @Override
  public boolean isValid(String value, ConstraintValidatorContext context) {
    if (value == null) return true;

    String sanitized = sanitizationService.sanitizeHtml(value, allowBasicFormatting);
    // Valid when the sanitizer removed nothing. It also collapses runs of whitespace and trims the
    // ends, which isn't unsafe: compare with the same spacing, so only removed text counts.
    return collapseWhitespace(sanitized).equals(collapseWhitespace(value));
  }

  private static String collapseWhitespace(String text) {
    return text.replaceAll("\\s+", " ").trim();
  }
}

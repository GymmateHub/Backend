package com.gymmate.shared.constants;

public enum AuditEventType {
  LOGIN_SUCCESS,
  LOGIN_FAILED,
  LOGOUT,
  PASSWORD_CHANGE,
  PASSWORD_RESET_REQUEST,
  PASSWORD_RESET_SUCCESS,
  ACCOUNT_LOCKED,
  ACCOUNT_UNLOCKED,
  MFA_ENABLED,
  MFA_DISABLED,
  TOKEN_REFRESH,
  SUSPICIOUS_ACTIVITY,
  DATA_ACCESS,
  PERMISSION_DENIED,
  RATE_LIMIT_EXCEEDED,
  /** A platform admin took an address off the email suppression list. */
  EMAIL_UNBLOCKED,
  /** A platform admin changed an organisation's plan. */
  PLAN_CHANGED,
  /** An owner put their gyms in the public directory, or took them out. */
  DIRECTORY_LISTING_CHANGED,
  /** A SUPER_ADMIN acted inside an organisation (X-Organisation-Id). */
  SUPER_ADMIN_ORG_OVERRIDE
}

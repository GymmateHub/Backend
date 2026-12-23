/**
 * The public gym directory: what people without an account see in the member app's guest mode.
 * Read-only, and only organisations whose owner opted in. Composes the other modules' public APIs.
 */
@org.springframework.modulith.ApplicationModule(
    displayName = "Public Directory"
)
package com.gymmate.directory;

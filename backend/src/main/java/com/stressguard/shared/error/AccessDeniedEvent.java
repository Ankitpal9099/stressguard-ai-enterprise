package com.stressguard.shared.error;

/** Published when a signed-in person was refused. The audit module listens; shared does not depend on it. */
public record AccessDeniedEvent(String method, String path) {
}

package org.moci.mechlib.example.rx78.motion;

/** 原 AdaptiveShieldGuard.Intercept 的本机所需字段。来源只用于短时辨认同一弹丸或武器。 */
record ShieldThreat(Object origin, float angle, double score) {
}

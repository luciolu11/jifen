package com.lys.points.domain.freeze;

public enum FreezeStatus {

    FROZEN,
    CONFIRMED,
    RELEASED,
    TIMEOUT_RELEASED;

    public boolean isFinished() {
        return this != FROZEN;
    }

    public boolean isReleased() {
        return this == RELEASED || this == TIMEOUT_RELEASED;
    }
}

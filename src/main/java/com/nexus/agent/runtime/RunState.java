package com.nexus.agent.runtime;

/** Run 状态机: CREATED → RUNNING ⇄ WAITING_APPROVAL → SUCCEEDED / FAILED / CANCELLED */
public enum RunState {
    CREATED, RUNNING, WAITING_APPROVAL, SUCCEEDED, FAILED, CANCELLED;

    public boolean terminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED;
    }
}

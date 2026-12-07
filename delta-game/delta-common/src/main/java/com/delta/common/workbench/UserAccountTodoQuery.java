package com.delta.common.workbench;

/** Queries lightweight customer onboarding tasks (password setup & WeChat notice binding) for the workbench. */
public interface UserAccountTodoQuery {
    record Status(boolean needsPassword, boolean needsWechatNotice) {}

    Status evaluate(long userId);
}

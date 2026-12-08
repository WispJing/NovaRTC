package io.github.xiaotang.novartc.server.hermes.llm;

import io.github.xiaotang.novartc.server.hermes.config.HermesProperties.ModelProfile;

import java.util.List;

public interface LlmClient {
    Completion chat(ModelProfile profile, List<Message> messages, long deadlineEpochMs);
}

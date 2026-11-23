package com.spdb.messageparse;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

@Component
public class ParseTaskAsyncExecutor implements ParseTaskLauncher {
    private final ObjectProvider<ParseTaskRunner> runnerProvider;
    private final ThreadPoolTaskExecutor executor;

    public ParseTaskAsyncExecutor(ObjectProvider<ParseTaskRunner> runnerProvider,
                                  @Qualifier("messageParseTaskExecutor") ThreadPoolTaskExecutor executor) {
        this.runnerProvider = runnerProvider;
        this.executor = executor;
    }

    @Override
    public void launch(long taskId) {
        executor.execute(() -> runnerProvider.getObject().run(taskId));
    }
}

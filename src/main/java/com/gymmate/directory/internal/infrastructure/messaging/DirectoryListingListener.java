package com.gymmate.directory.internal.infrastructure.messaging;

import com.gymmate.directory.internal.application.DirectoryService;
import com.gymmate.organisation.api.event.DirectoryListingChangedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Shows a change of listing at once. Runs on the owner's request, not asynchronously: once it
 * answers that their gyms are unlisted, they are.
 */
@Component
@RequiredArgsConstructor
class DirectoryListingListener {

    private final DirectoryService directory;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void on(DirectoryListingChangedEvent event) {
        directory.refresh();
    }
}

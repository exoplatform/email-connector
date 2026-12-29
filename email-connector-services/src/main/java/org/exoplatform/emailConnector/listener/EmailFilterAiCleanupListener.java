/**
 * Copyright (C) 2026 eXo Platform SAS
 *
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */
package org.exoplatform.emailConnector.listener;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import org.exoplatform.emailConnector.event.EmailAccountChangedEvent;
import org.exoplatform.emailConnector.event.EmailBoxCleanupEvent;
import org.exoplatform.emailConnector.service.EmailFilterService;

/**
 * Tells the AI add-on's side of the mail filters that a mailbox was disconnected, or
 * bound to another account (EXO-90956): the standing approvals the user gave the rules
 * of the mailbox that has gone no longer hold. They end once a disconnection, or the
 * connection of another account, has ended, whether it commits or rolls back: the
 * mailbox setting is removed or replaced by a write of its own, which a rollback does
 * not undo.
 */
@Component
public class EmailFilterAiCleanupListener {

  /**
   * Where this listener stands among the handlers of {@link EmailBoxCleanupEvent}:
   * before {@link ContactBookReleaseListener#RELEASE_ORDER}, the first of the others.
   * In a transaction, it runs ahead of the other handlers called on completion. With
   * no transaction, the handlers run one after the other as the event is raised, and
   * one that fails stops those after it.
   */
  public static final int    APPROVALS_ORDER = ContactBookReleaseListener.RELEASE_ORDER - 50;

  @Autowired
  private EmailFilterService emailFilterService;

  /**
   * Handles a mailbox that has been rebound or disconnected.
   *
   * @param event the raised event
   */
  // NOT_SUPPORTED: once a transaction has ended, its resources are still bound to the
  // thread, and the provider has to write in a transaction of its own.
  // fallbackExecution, as the other handlers of this event: a transactional listener
  // with no transaction in progress does not run otherwise.
  @Order(APPROVALS_ORDER)
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  public void handleEmailBoxCleanup(EmailBoxCleanupEvent event) {
    emailFilterService.onMailboxDisconnected(event.getUsername());
  }

  /**
   * Handles a mailbox bound to another account by a connection that raises no cleanup.
   *
   * @param event the raised event
   */
  @Order(APPROVALS_ORDER)
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  public void handleEmailAccountChanged(EmailAccountChangedEvent event) {
    emailFilterService.onMailboxDisconnected(event.getUsername());
  }
}

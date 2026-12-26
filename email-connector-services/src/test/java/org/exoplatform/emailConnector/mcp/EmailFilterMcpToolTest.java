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
package org.exoplatform.emailConnector.mcp;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.emailConnector.model.MailFilterRequest;
import org.exoplatform.emailConnector.service.EmailFilterRequestService;

/**
 * The tools that change a mail filter (EXO-98315).
 */
class EmailFilterMcpToolTest {

  private static final String USERNAME = "mary";

  /**
   * An approved change restarts the call's database session, open while its card waited,
   * before anything is read: else a stale filter or agreement could be read.
   */
  @Test
  void eachChangeReadsAfreshBeforeItIsMade() {
    EmailFilterRequestService service = mock(EmailFilterRequestService.class);
    EmailFilterMcpTool tool = new EmailFilterMcpTool(service) {
      @Override
      public String getCurrentUserName() {
        return USERNAME;
      }
    };
    try (MockedStatic<RequestLifeCycle> lifeCycle = mockStatic(RequestLifeCycle.class)) {
      InOrder order = inOrder(RequestLifeCycle.class, service);
      tool.createMailFilter("Bills", null, null, null, null, null, null, null, null);
      order.verify(lifeCycle, () -> RequestLifeCycle.restartTransaction());
      order.verify(service).apply(eq(MailFilterRequest.CREATE), eq(USERNAME), any());
      tool.setMailFilterEnabled("exo:1", "r1", "Bills", false);
      order.verify(lifeCycle, () -> RequestLifeCycle.restartTransaction());
      order.verify(service).apply(eq(MailFilterRequest.SET_ENABLED), eq(USERNAME), argThat(asked -> !asked.enabled()));
      tool.deleteMailFilter("exo:1", "r1", "Bills");
      order.verify(lifeCycle, () -> RequestLifeCycle.restartTransaction());
      order.verify(service).apply(eq(MailFilterRequest.DELETE), eq(USERNAME), argThat(asked -> "exo:1".equals(asked.filterId())));
      order.verifyNoMoreInteractions();
    }
  }
}

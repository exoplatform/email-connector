/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <gnu.org/licenses>.
 */
package org.exoplatform.emailConnector.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.emailConnector.exception.MailFilterRefusedException;
import org.exoplatform.emailConnector.model.MailFilterRequest;
import org.exoplatform.emailConnector.service.EmailFilterRequestService;

/**
 * The check of a mail filter change before its card (EXO-98315).
 */
@ExtendWith(MockitoExtension.class)
class EmailFilterWritePrecheckTest {

  @Mock
  private EmailFilterRequestService emailFilterRequestService;

  @InjectMocks
  private EmailFilterWritePrecheck  precheck;

  /**
   * The three tools that change a filter are checked, the list is not.
   */
  @Test
  void checksTheToolsThatChangeAFilter() {
    EmailFilterWritePrecheck.TOOLS.forEach(tool -> assertTrue(precheck.supports(tool)));
    assertFalse(precheck.supports("list_mail_filters"));
    assertFalse(precheck.supports(null));
  }

  /**
   * The call is checked for the user it runs as, its refusal passed on as worded; a
   * failure is a refusal too, that tells nothing of its cause: no card shows for a change
   * that was not checked.
   */
  @Test
  void passesTheRefusalOnAndRefusesWhatItCannotCheck() {
    precheck.check(MailFilterRequest.DELETE, Map.of("filterId", "exo:1"), "alice");
    ArgumentCaptor<MailFilterRequest> request = ArgumentCaptor.forClass(MailFilterRequest.class);
    verify(emailFilterRequestService).check(eq(MailFilterRequest.DELETE), eq("alice"), request.capture());
    assertEquals("exo:1", request.getValue().filterId());

    MailFilterRefusedException refusal = new MailFilterRefusedException("name is missing");
    doThrow(refusal).when(emailFilterRequestService).check(any(), any(), any());
    Map<String, Object> none = Map.of();
    assertSame(refusal, assertThrows(IllegalArgumentException.class, () -> precheck.check(MailFilterRequest.CREATE, none, "alice")));

    doThrow(new IllegalStateException("jdbc")).when(emailFilterRequestService).check(any(), any(), any());
    assertEquals(EmailFilterWritePrecheck.UNCHECKED,
                 assertThrows(IllegalArgumentException.class, () -> precheck.check(MailFilterRequest.CREATE, none, "alice")).getMessage());
  }
}

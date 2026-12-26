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

import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import org.exoplatform.emailConnector.exception.MailFilterRefusedException;
import org.exoplatform.emailConnector.model.MailFilterRequest;
import org.exoplatform.emailConnector.service.EmailFilterRequestService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import io.meeds.mcp.server.plugin.McpToolCallPrecheck;

/**
 * Refuses a change of the user's mail filters that can't be made before its approval card
 * shows (EXO-98315): an unknown folder, an address not confirmed for forwarding, a filter
 * that changed since it was read. The change makes every check again once approved.
 */
@Service(EmailFilterWritePrecheck.BEAN_NAME)
@Profile("mcp-server")
public class EmailFilterWritePrecheck implements McpToolCallPrecheck {

  /** The bean's name, unique across the add-ons' prechecks. */
  public static final String              BEAN_NAME = "emailFilterWritePrecheck";

  /** The tools whose calls this precheck checks. */
  public static final Set<String>         TOOLS     = Set.of(MailFilterRequest.CREATE,
                                                             MailFilterRequest.SET_ENABLED,
                                                             MailFilterRequest.DELETE);

  /** The refusal of a change that could not be checked. */
  static final String                     UNCHECKED = "The user's mail filters can't be checked right now. Tell the user to try "
      + "again later.";

  private static final Log                LOG       = ExoLogger.getLogger(EmailFilterWritePrecheck.class);

  private final EmailFilterRequestService emailFilterRequestService;

  /**
   * @param emailFilterRequestService the changes and their checks
   */
  @Autowired
  public EmailFilterWritePrecheck(EmailFilterRequestService emailFilterRequestService) {
    this.emailFilterRequestService = emailFilterRequestService;
  }

  /**
   * @param toolName the MCP tool name
   * @return true for the tools that change a filter
   */
  @Override
  public boolean supports(String toolName) {
    return toolName != null && TOOLS.contains(toolName);
  }

  /**
   * Checks the change as the approved call would.
   *
   * @param toolName the MCP tool name
   * @param arguments the call's arguments
   * @param username the user the call runs as
   * @throws IllegalArgumentException in words, when the change can't be made or checked
   */
  @Override
  public void check(String toolName, Map<String, Object> arguments, String username) {
    try {
      emailFilterRequestService.check(toolName, username, MailFilterRequest.of(arguments));
    } catch (MailFilterRefusedException e) {
      throw e;
    } catch (RuntimeException e) {
      LOG.warn("A mail filter change of user {} can't be checked before its approval", username, e);
      throw new IllegalArgumentException(UNCHECKED, e);
    }
  }

}

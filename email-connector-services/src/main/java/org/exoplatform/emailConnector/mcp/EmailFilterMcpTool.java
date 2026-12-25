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

import java.util.List;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import org.exoplatform.emailConnector.model.MailFilterActionModel;
import org.exoplatform.emailConnector.model.MailFilterConditionModel;
import org.exoplatform.emailConnector.model.MailFilterListModel;
import org.exoplatform.emailConnector.model.MailFilterModel;
import org.exoplatform.emailConnector.model.MailFilterRequest;
import org.exoplatform.emailConnector.service.EmailFilterRequestService;

import io.meeds.mcp.server.plugin.McpToolPlugin;

/**
 * The tools on the user's own mail filters (EXO-98315): the ones of the filters drawer,
 * listed, created, turned on or off and deleted. The user is the session's, never an
 * argument. The three that change a filter always show their approval card
 * ({@code always_ask} in the tools' definitions), and {@link EmailFilterWritePrecheck}
 * refuses a change that can't be made before its card.
 */
@Service
@Profile("mcp-server")
public class EmailFilterMcpTool implements McpToolPlugin {

  private final EmailFilterRequestService emailFilterRequestService;

  /**
   * @param emailFilterRequestService the changes and their checks
   */
  @Autowired
  public EmailFilterMcpTool(EmailFilterRequestService emailFilterRequestService) {
    this.emailFilterRequestService = emailFilterRequestService;
  }

  /**
   * Lists the user's mail filters, with the folders and categories a new one may name.
   *
   * @return the filters
   */
  public MailFilterListModel listMailFilters() {
    return emailFilterRequestService.list(getCurrentUserName());
  }

  /**
   * Creates a mail filter for the user's own mailbox.
   *
   * @param name its name
   * @param conditions which mails it is for
   * @param matchAll true, the default, when every condition must hold
   * @param actions what it does with them
   * @param assistantInstruction what an assistant is asked about each mail
   * @param assistantOutputs what the assistant's answer may do
   * @param assistantSuggestsActions whether the assistant may suggest actions
   * @param stopProcessing whether the filters after it are skipped
   * @param enabled false to create it turned off
   * @param mailServerAgreement true when the card must also ask the user's agreement that
   *          eXo manages filters on their mail server
   * @return the filter as saved
   */
  public MailFilterModel createMailFilter(String name,
                                          List<MailFilterConditionModel> conditions,
                                          Boolean matchAll,
                                          List<MailFilterActionModel> actions,
                                          String assistantInstruction,
                                          List<String> assistantOutputs,
                                          Boolean assistantSuggestsActions,
                                          Boolean stopProcessing,
                                          Boolean enabled,
                                          Boolean mailServerAgreement) {
    MailFilterRequest request = new MailFilterRequest(null,
                                                      null,
                                                      StringUtils.stripToNull(name),
                                                      !Boolean.FALSE.equals(matchAll),
                                                      conditions == null ? List.of() : conditions,
                                                      actions == null ? List.of() : actions,
                                                      StringUtils.stripToNull(assistantInstruction),
                                                      assistantOutputs == null ? List.of() : assistantOutputs,
                                                      Boolean.TRUE.equals(assistantSuggestsActions),
                                                      Boolean.TRUE.equals(stopProcessing),
                                                      enabled,
                                                      Boolean.TRUE.equals(mailServerAgreement));
    return emailFilterRequestService.apply(MailFilterRequest.CREATE, getCurrentUserName(), request);
  }

  /**
   * Turns one of the user's mail filters on or off.
   *
   * @param filterId the filter
   * @param revision its digest, as listed
   * @param name its name, as listed
   * @param enabled true to turn it on, false to turn it off
   * @param mailServerAgreement as for a creation
   * @return the filter as saved
   */
  public MailFilterModel setMailFilterEnabled(String filterId,
                                              String revision,
                                              String name,
                                              Boolean enabled,
                                              Boolean mailServerAgreement) {
    return emailFilterRequestService.apply(MailFilterRequest.SET_ENABLED,
                                           getCurrentUserName(),
                                           change(filterId, revision, name, enabled, mailServerAgreement));
  }

  /**
   * Deletes one of the user's mail filters.
   *
   * @param filterId the filter
   * @param revision its digest, as listed
   * @param name its name, as listed
   * @return the filter as it was
   */
  public MailFilterModel deleteMailFilter(String filterId, String revision, String name) {
    return emailFilterRequestService.apply(MailFilterRequest.DELETE,
                                           getCurrentUserName(),
                                           change(filterId, revision, name, null, null));
  }

  /**
   * @param filterId the filter
   * @param revision its digest
   * @param name its name
   * @param enabled its new state, or null
   * @param mailServerAgreement whether the card asks the agreement, or null
   * @return the change of an existing filter
   */
  private static MailFilterRequest change(String filterId,
                                          String revision,
                                          String name,
                                          Boolean enabled,
                                          Boolean mailServerAgreement) {
    return new MailFilterRequest(StringUtils.stripToNull(filterId),
                                 StringUtils.stripToNull(revision),
                                 StringUtils.stripToNull(name),
                                 true,
                                 List.of(),
                                 List.of(),
                                 null,
                                 List.of(),
                                 false,
                                 false,
                                 enabled,
                                 Boolean.TRUE.equals(mailServerAgreement));
  }

}

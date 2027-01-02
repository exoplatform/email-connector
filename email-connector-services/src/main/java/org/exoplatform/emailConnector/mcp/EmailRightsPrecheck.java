/*
 * Copyright (C) 2027 eXo Platform SAS.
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.emailConnector.exception.DelegationRevokedException;
import org.exoplatform.emailConnector.exception.MailboxRightMissingException;
import org.exoplatform.emailConnector.model.Email;
import org.exoplatform.emailConnector.model.EmailRecipient;
import org.exoplatform.emailConnector.model.EmailSender;
import org.exoplatform.emailConnector.model.FolderRole;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.MailboxRights;
import org.exoplatform.emailConnector.model.SharedMailboxEntry;
import org.exoplatform.emailConnector.service.EmailBoxService;
import org.exoplatform.emailConnector.service.EmailDelegationService;

import io.meeds.mcp.server.plugin.McpToolCallPrecheck;
import io.meeds.mcp.server.util.McpToolRights;

/**
 * Refuses the deletion or the archiving of emails, and the deletion of a draft,
 * before its user is asked to approve it, when they have no right to do it or
 * can't see what it is on (EXO-98516); and names these emails for the card. All
 * is read from the platform's own rows: no mail server is asked. It changes
 * nothing and replaces no check: {@link EmailMcpTool} reads the rights again
 * when the call runs.
 */
@Service(EmailRightsPrecheck.BEAN_NAME)
@Profile("mcp-server")
public class EmailRightsPrecheck implements McpToolCallPrecheck {

  /** The bean's name, unique across the add-ons' prechecks. */
  public static final String           BEAN_NAME    = "emailRightsPrecheck";

  private static final String          DELETE       = "delete_email";

  private static final String          ARCHIVE      = "archive_email";

  private static final String          DELETE_DRAFT = "delete_email_draft";

  /** The tools whose calls this precheck checks. */
  static final Set<String>             TOOLS        = Set.of(DELETE, ARCHIVE, DELETE_DRAFT);

  /** The emails a card can name: past it, none is, and the card says that it doesn't tell all. */
  static final int                     MAX_NAMED    = 50;

  private static final String          NO_FOLDER    =
                                                 "Not executed, and nothing was asked: this shared mailbox has no %s, so its emails can't be %s from here. Tell the user, and don't call it again for that.";

  /** The refusal of a deletion in a shared mailbox that has no Trash. */
  static final String                  MSG_NO_TRASH = NO_FOLDER.formatted("Trash", "deleted");

  /** The refusal of an archiving in a shared mailbox that has no Archive. */
  static final String                  MSG_NO_ARCHIVE = NO_FOLDER.formatted("Archive", "archived");

  private final EmailBoxService        emailBoxService;

  private final EmailDelegationService emailDelegationService;

  /**
   * @param emailBoxService reads the user's emails, drafts and folders
   * @param emailDelegationService reads the mailboxes shared with the user, and
   *          their rights there
   */
  @Autowired
  public EmailRightsPrecheck(EmailBoxService emailBoxService, EmailDelegationService emailDelegationService) {
    this.emailBoxService = emailBoxService;
    this.emailDelegationService = emailDelegationService;
  }

  /**
   * @param toolName the MCP tool name
   * @return true for the tools that delete or archive emails, or delete a draft
   */
  @Override
  public boolean supports(String toolName) {
    return toolName != null && TOOLS.contains(toolName);
  }

  /**
   * @param toolName the MCP tool name
   * @return true for every tool this precheck supports
   */
  @Override
  public boolean checksRights(String toolName) {
    return supports(toolName);
  }

  /**
   * @param toolName the MCP tool name
   * @param arguments the call arguments, camel-case keys
   * @param username the user the call runs as
   * @throws IllegalArgumentException with a text written for the assistant when
   *           the user has no right to do it, can't see what it is on, or names
   *           emails or a draft {@link EmailMcpTool} would refuse to act on
   */
  @Override
  public void check(String toolName, Map<String, Object> arguments, String username) {
    if (DELETE_DRAFT.equals(toolName)) {
      String draftId = text(arguments, "draftId");
      if (StringUtils.isNotBlank(draftId)) {
        Email draft = getDraft(arguments, username);
        if (draft == null) {
          throw McpToolRights.notFound();
        }
        EmailMcpTool.requireDeletable(draft, draftId, text(arguments, "subject"), texts(arguments, "to"));
      }
      return;
    }
    SharedMailboxEntry share = getShare(arguments, username);
    if (share != null) {
      checkShare(share, DELETE.equals(toolName), username);
    }
    Collection<Long> emailIds = ids(arguments, "emailIds");
    Collection<Long> mailRemoteIds = ids(arguments, "mailRemoteIds");
    EmailMcpTool.requireNoNull(arguments.get("emailIds") instanceof Collection<?> values ? values : null);
    EmailMcpTool.requireIdsInShare(emailIds, mailRemoteIds, share);
    List<Email> emails = new ArrayList<>();
    for (Long emailId : emailIds) {
      Email email = getEmail(emailId, share, username);
      if (email == null) {
        throw McpToolRights.notFound();
      }
      EmailMcpTool.requireInInbox(email, emailId, share);
      emails.add(email);
    }
    if (!emails.isEmpty()) {
      EmailMcpTool.requireSameMails(mailRemoteIds, emails.stream().map(Email::getMailRemoteId).toList());
    }
  }

  /**
   * Names the emails: {@code count}, and for each, from 1, {@code <n>.subject},
   * {@code <n>.sender}, the name or else the address, and {@code <n>.date}, in
   * milliseconds, when it is known; {@code mailbox}, the address of the shared
   * mailbox they are in; {@code trash}, for a deletion, whether the mailbox is
   * known to have a Trash. Names a draft: {@code subject} and
   * {@code recipients}, on a line each.
   *
   * @param toolName the MCP tool name
   * @param arguments the call arguments, camel-case keys
   * @param reader the user who reads the card
   * @return these facts; null when one of the emails is gone or isn't the
   *         reader's to see, or when there are more than {@value #MAX_NAMED}
   */
  @Override
  public Map<String, String> getFacts(String toolName, Map<String, Object> arguments, String reader) {
    if (DELETE_DRAFT.equals(toolName)) {
      Email draft = getDraft(arguments, reader);
      return draft == null ? null : // NOSONAR no facts isn't an empty set of them
                           Map.of("subject", StringUtils.defaultString(draft.getSubject()), "recipients", recipientsOf(draft));
    }
    SharedMailboxEntry share = getShare(arguments, reader);
    List<Email> emails = getEmails(arguments, share, reader);
    if (emails.isEmpty() || emails.size() > MAX_NAMED || emails.contains(null)) {
      return null; // NOSONAR as above
    }
    Map<String, String> facts = new LinkedHashMap<>();
    facts.put("count", String.valueOf(emails.size()));
    for (int i = 0; i < emails.size(); i++) {
      Email email = emails.get(i);
      facts.put((i + 1) + ".subject", StringUtils.defaultString(email.getSubject()));
      facts.put((i + 1) + ".sender", nameOf(email.getSender()));
      Date date = email.getReceivedDate();
      if (date != null) {
        facts.put((i + 1) + ".date", String.valueOf(date.getTime()));
      }
    }
    if (share != null) {
      facts.put("mailbox", StringUtils.defaultString(share.ownerMailbox()));
    }
    if (DELETE.equals(toolName)) {
      facts.put("trash", String.valueOf(share != null || hasTrash(reader)));
    }
    return facts;
  }

  /**
   * @param share the shared mailbox
   * @param delete true for a deletion, false for an archiving
   * @param username the user the call runs as
   * @throws IllegalArgumentException when the user's access doesn't let them
   *           take emails out of its inbox, or when they have nowhere to go
   */
  private void checkShare(SharedMailboxEntry share, boolean delete, String username) {
    String destination = emailDelegationService.roleFolderKey(username,
                                                              share.delegationId(),
                                                              delete ? FolderRole.TRASH : FolderRole.ARCHIVE);
    try {
      emailDelegationService.checkRight(username, share.folderKey(), MailboxRights.DELETE_MESSAGES);
      emailDelegationService.checkRight(username, share.folderKey(), MailboxRights.EXPUNGE);
      if (destination != null) {
        emailDelegationService.checkRight(username, destination, MailboxRights.INSERT);
      }
    } catch (MailboxRightMissingException e) {
      throw McpToolRights.notAllowed((delete ? "delete" : "archive") + " emails in this mailbox", "Its owner");
    } catch (DelegationRevokedException e) {
      throw McpToolRights.notFound();
    }
    if (destination == null) {
      throw new IllegalArgumentException(delete ? MSG_NO_TRASH : MSG_NO_ARCHIVE);
    }
  }

  /**
   * @param arguments the call arguments
   * @param username the user the call runs as
   * @return the shared mailbox it names, null for the user's own
   * @throws IllegalArgumentException when no such mailbox is shared with them
   */
  private SharedMailboxEntry getShare(Map<String, Object> arguments, String username) {
    String mailbox = text(arguments, "mailbox");
    if (StringUtils.isBlank(mailbox)) {
      return null;
    }
    try {
      return emailDelegationService.getSharedMailbox(username, mailbox);
    } catch (ObjectNotFoundException e) {
      throw McpToolRights.notFound();
    }
  }

  /**
   * @param arguments the call arguments
   * @param share the shared mailbox they name, null for the user's own
   * @param username the user who reads them
   * @return the emails the call is on, each once, null standing for one that
   *         can't be read; as {@link EmailMcpTool} reads them: their ids first,
   *         else their numbers in the user's own inbox
   */
  private List<Email> getEmails(Map<String, Object> arguments, SharedMailboxEntry share, String username) {
    Collection<Long> emailIds = ids(arguments, "emailIds");
    if (!emailIds.isEmpty()) {
      return emailIds.stream().limit(MAX_NAMED + 1L).map(id -> getEmail(id, share, username)).toList();
    }
    return share != null ? List.of() :
                         ids(arguments, "mailRemoteIds").stream().limit(MAX_NAMED + 1L).map(id -> getInboxEmail(id, username)).toList();
  }

  /**
   * @param emailId the email's id
   * @param share the shared mailbox it is in, null for the user's own
   * @param username the user who reads it
   * @return the email, null when it isn't in that mailbox
   */
  private Email getEmail(long emailId, SharedMailboxEntry share, String username) {
    try {
      return share == null ? emailBoxService.getOwnMailboxEmailById(emailId, username) :
                           emailBoxService.getSharedMailboxEmailById(emailId, username, share.delegationId());
    } catch (IllegalAccessException e) {
      return null;
    }
  }

  /**
   * @param mailRemoteId the email's number in the user's own inbox
   * @param username the user who reads it
   * @return the email, null when the inbox has none with that number
   */
  private Email getInboxEmail(long mailRemoteId, String username) {
    try {
      return emailBoxService.getEmailByMailRemoteIdAndUserId(mailRemoteId, username, MailFolder.INBOX, false, false, false, false);
    } catch (IllegalAccessException e) {
      return null;
    }
  }

  /**
   * @param arguments the call arguments
   * @param username the user who reads it
   * @return their draft, null when they have none with that id
   */
  private Email getDraft(Map<String, Object> arguments, String username) {
    String draftId = StringUtils.trimToNull(text(arguments, "draftId"));
    try {
      return draftId == null ? null : emailBoxService.getDraft(draftId, username);
    } catch (IllegalAccessException e) {
      return null;
    }
  }

  /**
   * @param username the user
   * @return whether their own mailbox is known to have a Trash, from what the
   *         platform last read of it
   */
  private boolean hasTrash(String username) {
    try {
      return emailBoxService.getFolders(username, false)
                            .getFolders()
                            .stream()
                            .anyMatch(folder -> MailFolder.TRASH.equals(folder.getKey()));
    } catch (IllegalAccessException e) {
      return false;
    }
  }

  /**
   * @param draft a draft
   * @return its recipients, the hidden ones included, on a line each
   */
  private static String recipientsOf(Email draft) {
    List<EmailRecipient> recipients = new ArrayList<>();
    for (List<EmailRecipient> some : Arrays.asList(draft.getTo(), draft.getCc(), draft.getBcc())) {
      recipients.addAll(some == null ? List.of() : some);
    }
    return String.join("\n",
                       recipients.stream()
                                 .map(recipient -> StringUtils.defaultIfBlank(recipient.getName(), recipient.getAddress()))
                                 .filter(StringUtils::isNotBlank)
                                 .toList());
  }

  /**
   * @param sender who sent an email, null when it isn't known
   * @return their name, else their address, else an empty text
   */
  private static String nameOf(EmailSender sender) {
    return sender == null ? "" : StringUtils.defaultString(StringUtils.defaultIfBlank(sender.getName(), sender.getAddress()));
  }

  /**
   * @param arguments the call arguments
   * @param name an argument's name
   * @return its value as a text, null when it is absent
   */
  private static String text(Map<String, Object> arguments, String name) {
    return Objects.toString(arguments.get(name), null);
  }

  /**
   * @param arguments the call arguments
   * @param name the name of an argument that lists texts
   * @return its texts, null when it lists none
   */
  private static List<String> texts(Map<String, Object> arguments, String name) {
    return arguments.get(name) instanceof Collection<?> values ? values.stream().map(value -> Objects.toString(value, null)).toList() : null; // NOSONAR as the tool receives it
  }

  /**
   * @param arguments the call arguments
   * @param name the name of an argument that lists ids
   * @return its ids, each once, in order; what is no whole number is left to
   *         the tool, which refuses it
   */
  private static Collection<Long> ids(Map<String, Object> arguments, String name) {
    if (!(arguments.get(name) instanceof Collection<?> values)) {
      return Collections.emptyList();
    }
    return values.stream()
                 .filter(Objects::nonNull)
                 .map(value -> McpToolRights.id(Map.of(name, value), name))
                 .filter(Objects::nonNull)
                 .distinct()
                 .toList();
  }

}

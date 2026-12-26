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
package org.exoplatform.emailConnector.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.emailConnector.exception.MailFilterOutdatedException;
import org.exoplatform.emailConnector.exception.MailFilterRefusedException;
import org.exoplatform.emailConnector.exception.ServerRuleConflictException;
import org.exoplatform.emailConnector.exception.ServerRuleUnavailableException;
import org.exoplatform.emailConnector.exception.ServerRuleUnsupportedException;
import org.exoplatform.emailConnector.model.EmailCategory;
import org.exoplatform.emailConnector.model.EmailFilter;
import org.exoplatform.emailConnector.model.EmailFolder;
import org.exoplatform.emailConnector.model.FilterAction;
import org.exoplatform.emailConnector.model.FilterPreview;
import org.exoplatform.emailConnector.model.MailFilterActionModel;
import org.exoplatform.emailConnector.model.MailFilterCard;
import org.exoplatform.emailConnector.model.MailFilterConditionModel;
import org.exoplatform.emailConnector.model.MailFilterListModel;
import org.exoplatform.emailConnector.model.MailFilterModel;
import org.exoplatform.emailConnector.model.MailFilterRequest;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.ServerRule;
import org.exoplatform.emailConnector.utils.HiddenCharacters;
import org.exoplatform.emailConnector.service.filters.FilterConditionEvaluator;
import org.exoplatform.emailConnector.service.rules.ForwardingGuard;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import io.meeds.social.util.JsonUtils;

/**
 * The changes of the user's mail filters an assistant asks for (EXO-98315), over
 * {@link EmailFilterService}, which the filters drawer saves through: folders and
 * categories by name, the filters of eXo and those of the mail server in one list, and
 * refusals in words.
 * <p>
 * The check before the approval card, the card and the approved change all go through
 * {@link #prepare}, so that the card shows what the change does. A change of an existing
 * filter carries the digest of the filter as the assistant read it, and is refused when
 * the filter does something else since.
 */
@Service
public class EmailFilterRequestService {

  /** Where the filter runs: on the mail server, as mails arrive. */
  public static final String             ON_MAIL_SERVER   = "MAIL_SERVER";

  /** Where the filter runs: in eXo, after each sync. */
  public static final String             ON_EXO           = "EXO";

  /** What the assistant is told of a filter turned off for a reason that has no words. */
  private static final String            FAILED_FILTER    = "The filter failed, so eXo turned it off.";

  /** What the assistant is told of a failure. */
  static final String                    FAILED           = "The mail filters can't be read or changed right now. Read them again with "
      + "list_mail_filters before trying again, or tell the user to try later.";

  /** The refusal of a server filter the mail server can't be asked about. */
  static final String                    SERVER_UNREAD    = "The user's mail server can't be used right now, so its filters "
      + "can't be read or changed. Tell the user to try again later.";

  private static final Log               LOG              = ExoLogger.getLogger(EmailFilterRequestService.class);

  private static final String            EXO_PREFIX       = "exo:";

  private static final String            SERVER_PREFIX    = "server:";

  private static final String            ARCHIVE_NAME     = "Archive";

  /** Follows the name of a folder of the user's own called Archive, which is not the mailbox's archive. */
  private static final String            OWN_FOLDER       = " (own folder)";

  /** What the assistant's answer does when the request doesn't say. */
  private static final List<String>      DEFAULT_OUTPUTS  = List.of("NOTE");

  /** The fields eXo alone reads. */
  private static final Set<String>       EXO_FIELDS       = Set.of(FilterConditionEvaluator.BODY,
                                                                   FilterConditionEvaluator.SUBJECT_OR_BODY,
                                                                   FilterConditionEvaluator.HAS_ATTACHMENT,
                                                                   FilterConditionEvaluator.CATEGORY);

  /** The service's codes in words the assistant can act on. */
  private static final Map<String, String> MESSAGES       = messages();

  private final EmailFilterService       emailFilterService;

  private final EmailServerRuleService   emailServerRuleService;

  private final EmailFolderService       emailFolderService;

  private final EmailBoxService          emailBoxService;

  /**
   * @param emailFilterService the filters, their checks and their save
   * @param emailServerRuleService the filters the mail server holds
   * @param emailFolderService the user's folders
   * @param emailBoxService the user's categories
   */
  @Autowired
  public EmailFilterRequestService(EmailFilterService emailFilterService,
                                   EmailServerRuleService emailServerRuleService,
                                   EmailFolderService emailFolderService,
                                   EmailBoxService emailBoxService) {
    this.emailFilterService = emailFilterService;
    this.emailServerRuleService = emailServerRuleService;
    this.emailFolderService = emailFolderService;
    this.emailBoxService = emailBoxService;
  }

  /**
   * The user's filters, those of the mail server first, with the folders and categories a
   * new one may name. Writes nothing.
   *
   * @param username the user
   * @return the list; without the mail server's filters, and saying so, when it can't be
   *         read
   * @throws MailFilterRefusedException when the user has no filters to read
   */
  public MailFilterListModel list(String username) {
    try {
      List<EmailFilter> own = emailFilterService.readFilters(username);
      MailFilterNames names = names(username);
      List<MailFilterModel> filters = new ArrayList<>();
      String note = null;
      try {
        serverRules(username).forEach(rule -> filters.add(toModel(filterOf(rule), names.with(rule))));
      } catch (ServerRuleUnavailableException e) {
        LOG.debug("The mail server's filters of user {} can't be listed: {}", username, e.getMessage());
        note = "The mail server can't be read right now: filters it runs itself, if any, are missing from this list.";
      }
      own.forEach(filter -> filters.add(toModel(filter, names)));
      List<String> folders = new ArrayList<>();
      folders.add(ARCHIVE_NAME);
      ownFolders(username).stream()
                          .filter(EmailFolder::isSyncEnabled)
                          .map(folder -> names.folders().get(folder.getKey()))
                          .forEach(folders::add);
      return new MailFilterListModel(filters, folders, List.copyOf(names.categories().values()), note);
    } catch (Exception e) {
      throw refusal(e);
    }
  }

  /**
   * Refuses a change that would be refused once approved, changing nothing.
   *
   * @param tool the tool called, one of {@link MailFilterRequest}'s
   * @param username the user
   * @param request the change
   * @throws MailFilterRefusedException when it would be refused
   */
  public void check(String tool, String username, MailFilterRequest request) {
    prepare(tool, username, request);
  }

  /**
   * What the approval card of a change shows.
   *
   * @param tool the tool called, one of {@link MailFilterRequest}'s
   * @param username the user
   * @param request the change
   * @return the filter as the server reads it, and what approving agrees to
   * @throws MailFilterRefusedException when the change would be refused
   */
  public MailFilterCard card(String tool, String username, MailFilterRequest request) {
    MailFilterChange prepared = prepare(tool, username, request);
    boolean runs = MailFilterRequest.CREATE.equals(tool)
        || MailFilterRequest.SET_ENABLED.equals(tool) && Boolean.TRUE.equals(request.enabled());
    return new MailFilterCard(toModel(prepared.filter(), prepared.names()),
                              prepared.agreement(),
                              runs ? preview(username, prepared.filter()) : null);
  }

  /**
   * Records the agreement the approval card of a change asks for, once the user confirms
   * it there. Only the card's own request does it, never the assistant's call. Nothing is
   * recorded for a change that would be refused, nor for one that doesn't need it.
   *
   * @param tool the tool called, one of {@link MailFilterRequest}'s
   * @param username the user
   * @param request the change
   * @throws MailFilterRefusedException when the change would be refused
   */
  public void agree(String tool, String username, MailFilterRequest request) {
    if (prepare(tool, username, request).agreement()) {
      emailServerRuleService.recordConsent(username);
    }
  }

  /**
   * Makes an approved change, every check made again. It never agrees for the user that
   * eXo manages their mail server's filters: it is refused when that isn't recorded.
   *
   * @param tool the tool called, one of {@link MailFilterRequest}'s
   * @param username the user
   * @param request the change
   * @return the filter as saved, or as it was when deleted
   * @throws MailFilterRefusedException when it is refused; nothing changed then
   */
  public MailFilterModel apply(String tool, String username, MailFilterRequest request) {
    MailFilterChange prepared = prepare(tool, username, request);
    if (prepared.agreement()) {
      throw new MailFilterRefusedException(MESSAGES.get(EmailServerRuleService.CONSENT_REQUIRED));
    }
    EmailFilter filter = prepared.filter();
    String ref = prepared.ref();
    Long id = prepared.id();
    try {
      EmailFilter saved = filter;
      if (MailFilterRequest.DELETE.equals(tool)) {
        if (ref == null) {
          emailFilterService.deleteFilter(username, null, id, false);
        } else {
          emailServerRuleService.deleteRule(username, null, ref, false);
        }
      } else if (filter.isEnabled() || MailFilterRequest.CREATE.equals(tool)) {
        saved = emailFilterService.saveRouted(username, null, filter, ref, id, false, false);
      } else if (ref == null) {
        saved = emailFilterService.turnOffFilter(username, id);
      } else {
        emailServerRuleService.turnOffRule(username, ref);
      }
      return toModel(saved, prepared.names());
    } catch (Exception e) {
      throw refusal(e);
    }
  }

  /**
   * Reads and checks a change.
   *
   * @param tool the tool called
   * @param username the user
   * @param request the change
   * @return the filter as it becomes, or as it is for a deletion
   * @throws MailFilterRefusedException when it is refused
   */
  private MailFilterChange prepare(String tool, String username, MailFilterRequest request) {
    try {
      return switch (tool) {
      case MailFilterRequest.CREATE -> prepareCreation(username, request);
      case MailFilterRequest.SET_ENABLED -> prepareSwitch(username, request);
      case MailFilterRequest.DELETE -> {
        MailFilterChange stored = stored(username, request);
        if (stored.filter().isProvided()) {
          throw new MailFilterRefusedException(MESSAGES.get(EmailFilterService.PROVIDED));
        }
        yield stored;
      }
      default -> throw new MailFilterRefusedException("Unknown mail filter change.");
      };
    } catch (Exception e) {
      throw refusal(e);
    }
  }

  /**
   * Reads and checks a filter to create.
   *
   * @param username the user
   * @param request the filter
   * @return the filter, normalised
   * @throws ObjectNotFoundException when the feature is off, or no mailbox is connected
   * @throws IllegalAccessException when the user may not use their mailbox's filters
   * @throws ServerRuleUnavailableException when the server, needed, cannot be used
   */
  private MailFilterChange prepareCreation(String username, MailFilterRequest request) throws ObjectNotFoundException,
                                                                               IllegalAccessException,
                                                                               ServerRuleUnavailableException {
    List<EmailFilter> own = emailFilterService.readFilters(username);
    if (request.name() == null) {
      throw new MailFilterRefusedException("name is missing: give the filter a short name.");
    }
    if (request.conditions().isEmpty()) {
      throw new MailFilterRefusedException("conditions is empty: a filter needs at least one. Ask the user which mails it is "
          + "for, and don't invent a condition that matches every mail.");
    }
    if (request.actions().isEmpty() && request.assistantInstruction() == null) {
      throw new MailFilterRefusedException("The filter does nothing: give at least one of actions or assistant_instruction. "
          + "Ask the user what should happen to these mails.");
    }
    if (request.assistantInstruction() == null && (!request.assistantOutputs().isEmpty() || request.assistantSuggestsActions())) {
      throw new MailFilterRefusedException("assistant_outputs and assistant_suggests_actions need assistant_instruction: "
          + "say what the assistant is asked, or leave them out.");
    }
    checkShown(request);
    checkNewName(username, request.name(), own);
    MailFilterNames names = names(username);
    EmailFilter filter = new EmailFilter();
    filter.setName(request.name());
    filter.setEnabled(!Boolean.FALSE.equals(request.enabled()));
    filter.setMatchAll(request.matchAll());
    filter.setStopProcessing(request.stopProcessing());
    filter.setConditions(conditions(request.conditions(), names));
    filter.setActions(actions(username, request, names));
    EmailFilter planned = emailFilterService.plan(username, filter, false);
    if (!EmailFilter.KIND_SERVER.equals(planned.getKind()) && own.size() >= EmailFilterService.MAX_FILTERS) {
      throw new IllegalArgumentException(EmailFilterService.TOO_MANY);
    }
    return new MailFilterChange(planned, null, null, agreement(username, planned), names);
  }

  /**
   * Reads and checks a filter to turn on or off. Turning one on checks the whole filter
   * again, its forward included; turning one off never asks more than the filter itself.
   *
   * @param username the user
   * @param request the filter and its new state
   * @return the filter in its new state
   * @throws ObjectNotFoundException when the feature is off, or no mailbox is connected
   * @throws IllegalAccessException when the user may not use their mailbox's filters, or
   *           the filter forwards where the forwarding checks do not allow
   * @throws ServerRuleUnavailableException when the server, needed, cannot be used
   */
  private MailFilterChange prepareSwitch(String username, MailFilterRequest request) throws ObjectNotFoundException,
                                                                             IllegalAccessException,
                                                                             ServerRuleUnavailableException {
    if (request.enabled() == null) {
      throw new MailFilterRefusedException("enabled is missing: send true to turn the filter on, false to turn it off.");
    }
    MailFilterChange stored = stored(username, request);
    if (stored.filter().isEnabled() == request.enabled()) {
      throw new MailFilterOutdatedException(request.enabled() ? "This filter is already on: tell the user."
                                                              : "This filter is already off: tell the user.");
    }
    EmailFilter filter = stored.filter();
    filter.setEnabled(request.enabled());
    if (!filter.isEnabled()) {
      return stored;
    }
    EmailFilter planned = emailFilterService.plan(username, filter, stored.ref() != null);
    planned.setId(filter.getId());
    planned.setServerRuleRef(filter.getServerRuleRef());
    planned.setProvided(filter.isProvided());
    return new MailFilterChange(planned, stored.id(), stored.ref(), agreement(username, planned), stored.names());
  }

  /**
   * The stored filter a change names, when it is still the one the assistant read.
   *
   * @param username the user
   * @param request the change
   * @return the filter as stored
   * @throws ObjectNotFoundException when the feature is off, or no mailbox is connected
   * @throws IllegalAccessException when the user may not use their mailbox's filters
   * @throws ServerRuleUnavailableException when the server, needed, cannot be read
   */
  private MailFilterChange stored(String username, MailFilterRequest request) throws ObjectNotFoundException,
                                                                      IllegalAccessException,
                                                                      ServerRuleUnavailableException {
    List<EmailFilter> own = emailFilterService.readFilters(username);
    String filterId = StringUtils.defaultString(request.filterId());
    MailFilterNames names = names(username);
    EmailFilter filter = null;
    if (filterId.startsWith(SERVER_PREFIX)) {
      ServerRule rule = serverRules(username).stream()
                                             .filter(candidate -> filterId.equals(SERVER_PREFIX + candidate.ref()))
                                             .findFirst()
                                             .orElse(null);
      if (rule != null) {
        filter = filterOf(rule);
        names = names.with(rule);
      }
    } else {
      filter = own.stream().filter(candidate -> filterId.equals(EXO_PREFIX + candidate.getId())).findFirst().orElse(null);
    }
    if (filter == null) {
      throw new MailFilterOutdatedException("filter_id names none of the user's filters: read them with list_mail_filters and "
          + "pass the filter_id it gives.");
    }
    if (!revision(filter).equals(request.revision()) || !HiddenCharacters.readAlike(filter.getName(), request.name())) {
      throw new MailFilterOutdatedException("revision or name is not this filter's as it is now: read it again with "
          + "list_mail_filters, pass both exactly as it gives them, and tell the user if the filter changed.");
    }
    boolean server = filterId.startsWith(SERVER_PREFIX);
    return new MailFilterChange(filter,
                        server ? null : filter.getId(),
                        server ? filterId.substring(SERVER_PREFIX.length()) : null,
                        false,
                        names);
  }

  /**
   * Refuses a new filter whose card would not show the whole of its texts. A folder's or a
   * category's name isn't looked at: the card shows the user's own.
   *
   * @param request the filter
   * @throws MailFilterRefusedException when a text holds a character that doesn't show
   */
  private static void checkShown(MailFilterRequest request) {
    boolean hidden = HiddenCharacters.isIn(request.name()) || HiddenCharacters.isIn(request.assistantInstruction())
        || request.conditions()
                  .stream()
                  .filter(condition -> !FilterConditionEvaluator.CATEGORY.equals(upper(condition.field())))
                  .anyMatch(condition -> HiddenCharacters.isIn(condition.value()) || HiddenCharacters.isIn(condition.header()));
    if (hidden) {
      throw new MailFilterRefusedException("A text holds characters that don't show, so the user couldn't check it: "
          + "send it without them.");
    }
  }

  /**
   * Refuses a name one of the user's filters has already: two filters of one name can't be
   * told apart in a conversation, and a repeated call would create the filter twice. The
   * mail server's names are left out when it can't be read.
   *
   * @param username the user
   * @param name the name
   * @param own the filters eXo keeps
   * @throws ObjectNotFoundException when no mailbox is connected
   * @throws IllegalAccessException when the user may not use their mailbox's filters
   */
  private void checkNewName(String username, String name, List<EmailFilter> own) throws ObjectNotFoundException,
                                                                                 IllegalAccessException {
    List<String> taken = new ArrayList<>(own.stream().map(EmailFilter::getName).toList());
    try {
      serverRules(username).stream().map(ServerRule::name).forEach(taken::add);
    } catch (ServerRuleUnavailableException e) {
      LOG.debug("The mail server's filter names of user {} can't be read: {}", username, e.getMessage());
    }
    if (taken.stream().anyMatch(other -> HiddenCharacters.readAlike(other, name))) {
      throw new MailFilterRefusedException("The user already has a filter with this name: read it with list_mail_filters. If "
          + "it does what they want, tell them; otherwise choose another name.");
    }
  }

  /**
   * Whether the change needs the user's agreement that eXo manages the filters on their
   * mail server, which is asked once and isn't recorded yet.
   *
   * @param username the user
   * @param filter the filter, its kind set
   * @return true when the card asks for it
   */
  private boolean agreement(String username, EmailFilter filter) {
    boolean written = EmailFilter.KIND_SERVER.equals(filter.getKind())
        || EmailFilter.KIND_HOP.equals(filter.getKind()) && filter.isEnabled();
    return written && !emailServerRuleService.hasConsented(username);
  }

  /**
   * Reads the conditions, each checked on its own so that a refusal names it.
   *
   * @param requested the conditions asked for
   * @param names the user's categories
   * @return the conditions
   * @throws MailFilterRefusedException for the first one that is not valid
   */
  private static List<ServerRule.Condition> conditions(List<MailFilterConditionModel> requested, MailFilterNames names) {
    List<ServerRule.Condition> conditions = new ArrayList<>();
    for (int i = 0; i < requested.size(); i++) {
      MailFilterConditionModel condition = requested.get(i);
      String field = upper(condition.field());
      String operator = upper(condition.operator());
      // A mail server compares the spaces as they are, and most mails hold ordinary ones.
      String value = HiddenCharacters.withOrdinarySpaces(condition.value());
      boolean exoOnly = EXO_FIELDS.contains(field);
      if (!exoOnly && !ServerRule.FIELDS.contains(field)) {
        throw new MailFilterRefusedException("conditions[" + i + "].field is not one a filter reads. Fields: "
            + String.join(", ", ServerRule.FIELDS) + ", BODY, SUBJECT_OR_BODY, HAS_ATTACHMENT, CATEGORY.");
      }
      if (FilterConditionEvaluator.CATEGORY.equals(field)) {
        value = names.categoryKey(value);
        if (value == null) {
          throw new MailFilterRefusedException("conditions[" + i + "].value names no category of the user. Categories: "
              + String.join(", ", names.categories().values()) + ".");
        }
      }
      ServerRule.Condition read = new ServerRule.Condition(field, operator, condition.header(), value);
      try {
        conditions.addAll(EmailFilterService.validatedConditions(List.of(read),
                                                                 exoOnly ? EmailFilter.KIND_EXO : EmailFilter.KIND_SERVER));
      } catch (IllegalArgumentException e) {
        throw new MailFilterRefusedException("conditions[" + i + "] is not valid. " + field + " takes the operators "
            + operators(field) + ".", e);
      }
    }
    return conditions;
  }

  /**
   * Reads the actions and the assistant's instruction.
   *
   * @param username the user
   * @param request the filter asked for
   * @param names the user's categories
   * @return the actions
   * @throws MailFilterRefusedException for the first one that is not valid
   */
  private List<FilterAction> actions(String username, MailFilterRequest request, MailFilterNames names) {
    List<FilterAction> actions = new ArrayList<>();
    if (request.assistantInstruction() != null) {
      List<String> outputs = request.assistantOutputs().isEmpty() ? DEFAULT_OUTPUTS
                                                                 : request.assistantOutputs()
                                                                          .stream()
                                                                          .map(EmailFilterRequestService::upper)
                                                                          .distinct()
                                                                          .toList();
      if (!FilterAction.AGENT_OUTPUTS.containsAll(outputs)) {
        throw new MailFilterRefusedException("assistant_outputs holds an unknown value. Values: "
            + String.join(", ", FilterAction.AGENT_OUTPUTS) + ".");
      }
      if (request.assistantInstruction().length() > EmailFilterService.MAX_INSTRUCTION_LENGTH) {
        throw new MailFilterRefusedException("assistant_instruction is too long: at most "
            + EmailFilterService.MAX_INSTRUCTION_LENGTH + " characters.");
      }
      actions.add(new FilterAction(FilterAction.AGENT,
                                   null,
                                   null,
                                   EmailFilterService.SEED_AGENT_MARKER,
                                   request.assistantInstruction(),
                                   outputs,
                                   null,
                                   null,
                                   request.assistantSuggestsActions()));
    }
    for (int i = 0; i < request.actions().size(); i++) {
      MailFilterActionModel action = request.actions().get(i);
      String type = upper(action.type());
      if (!FilterAction.TYPES.contains(type) || FilterAction.AGENT.equals(type)) {
        throw new MailFilterRefusedException("actions[" + i + "].type is not one a filter does. Types: "
            + String.join(", ", FilterAction.TYPES.stream().filter(known -> !FilterAction.AGENT.equals(known)).toList())
            + ". For an assistant, use assistant_instruction.");
      }
      String folderKey = FilterAction.MOVE_TO_FOLDER.equals(type) ? folderKey(username, action.folder(), i) : null;
      Long categoryId = null;
      if (FilterAction.ADD_CATEGORY.equals(type)) {
        categoryId = names.categoryId(action.category());
        if (categoryId == null) {
          throw new MailFilterRefusedException("actions[" + i + "].category names no category of the user. Categories: "
              + String.join(", ", names.categories().values()) + ".");
        }
      }
      if (FilterAction.FORWARD.equals(type) && action.address() == null) {
        throw new MailFilterRefusedException("actions[" + i + "].address is missing: the address a copy goes to.");
      }
      actions.add(new FilterAction(type,
                                   folderKey,
                                   categoryId,
                                   null,
                                   null,
                                   null,
                                   null,
                                   FilterAction.FORWARD.equals(type) ? action.address() : null));
    }
    return actions;
  }

  /**
   * The key of the user's own folder of a name, its full name on the mail server, or
   * Archive.
   *
   * @param username the user
   * @param name the name
   * @param index the action's place, for the refusal
   * @return the folder's key
   * @throws MailFilterRefusedException when no folder, or several, have the name, or eXo
   *           does not follow the folder
   */
  private String folderKey(String username, String name, int index) {
    if (HiddenCharacters.readAlike(ARCHIVE_NAME, name)) {
      return MailFolder.ARCHIVE;
    }
    List<EmailFolder> folders = ownFolders(username);
    Map<String, String> labels = folderLabels(folders);
    List<EmailFolder> named = folders.stream().filter(folder -> labels.get(folder.getKey()).equals(name)).toList();
    if (named.isEmpty() && name != null) {
      named = folders.stream().filter(folder -> HiddenCharacters.readAlike(labels.get(folder.getKey()), name)).toList();
    }
    if (named.isEmpty() && name != null) {
      named = folders.stream().filter(folder -> HiddenCharacters.readAlike(folder.getRemoteName(), name)).toList();
    }
    if (named.isEmpty() && name != null) {
      named = folders.stream().filter(folder -> HiddenCharacters.readAlike(folder.getDisplayName(), name)).toList();
    }
    if (named.isEmpty()) {
      List<String> known = new ArrayList<>(List.of(ARCHIVE_NAME));
      folders.stream().filter(EmailFolder::isSyncEnabled).map(folder -> labels.get(folder.getKey())).forEach(known::add);
      throw new MailFilterRefusedException("actions[" + index + "].folder names no folder of the user. Folders: "
          + String.join(", ", known) + ". You can't create a folder: the user does it in the Email app.");
    }
    if (named.size() > 1) {
      throw new MailFilterRefusedException("actions[" + index + "].folder names several folders: ask the user which one, and "
          + "send its full name. Full names: " + String.join(", ", named.stream().map(folder -> labels.get(folder.getKey())).toList())
          + ".");
    }
    if (!named.get(0).isSyncEnabled()) {
      throw new MailFilterRefusedException(MESSAGES.get(EmailServerRuleService.FOLDER_NOT_MIRRORED));
    }
    String label = labels.get(named.get(0).getKey());
    if (labels.values().stream().filter(other -> HiddenCharacters.lookSame(other, label)).count() > 1) {
      throw new MailFilterRefusedException("actions[" + index + "].folder names one of two folders whose names look the same, so "
          + "the user couldn't check it: they rename one of them in the Email app.");
    }
    return named.get(0).getKey();
  }

  /**
   * @param username the user
   * @return the folders of the user's own mailbox that are still there
   */
  private List<EmailFolder> ownFolders(String username) {
    List<EmailFolder> folders = emailFolderService.getFolders(username);
    return folders == null ? List.of()
                           : folders.stream().filter(folder -> !folder.isMissing() && folder.getDelegationId() == null).toList();
  }

  /**
   * What each folder is called on a card and to the assistant: its short name, or its full
   * name on the mail server when another folder has the same short name, so that no two
   * folders read alike.
   *
   * @param folders the user's own folders
   * @return the folders' names by key
   */
  private static Map<String, String> folderLabels(List<EmailFolder> folders) {
    Map<String, String> labels = new LinkedHashMap<>();
    for (EmailFolder folder : folders) {
      String name = folder.getDisplayName();
      boolean shared = HiddenCharacters.readAlike(ARCHIVE_NAME, name)
          || folders.stream().filter(other -> HiddenCharacters.readAlike(other.getDisplayName(), name)).count() > 1;
      String label = shared ? folder.getRemoteName() : name;
      labels.put(folder.getKey(), HiddenCharacters.readAlike(ARCHIVE_NAME, label) ? label + OWN_FOLDER : label);
    }
    return labels;
  }

  /**
   * The filters the mail server runs itself; the server half of a filter eXo runs is not
   * one of them.
   *
   * @param username the user
   * @return the rules, none when eXo manages none there
   * @throws ObjectNotFoundException when no mailbox is connected
   * @throws IllegalAccessException when the user may not use their mailbox's filters
   * @throws ServerRuleUnavailableException when the server cannot be read
   */
  private List<ServerRule> serverRules(String username) throws ObjectNotFoundException,
                                                        IllegalAccessException,
                                                        ServerRuleUnavailableException {
    try {
      return emailServerRuleService.getServerRules(username, null).getRules().stream().filter(rule -> !rule.isHop()).toList();
    } catch (ObjectNotFoundException e) {
      if (EmailServerRuleService.DISABLED.equals(e.getMessage())) {
        return List.of();
      }
      throw e;
    }
  }

  /**
   * @param rule a rule of the mail server
   * @return it as a filter
   */
  private static EmailFilter filterOf(ServerRule rule) {
    EmailFilter filter = new EmailFilter();
    filter.setKind(EmailFilter.KIND_SERVER);
    filter.setServerRuleRef(rule.ref());
    filter.setName(rule.name());
    filter.setEnabled(rule.enabled());
    filter.setMatchAll(rule.matchAll());
    filter.setConditions(rule.conditions());
    filter.setActions(rule.actions()
                          .stream()
                          .map(action -> new FilterAction(action.type(),
                                                          action.folderKey(),
                                                          null,
                                                          null,
                                                          null,
                                                          null,
                                                          null,
                                                          action.destination()))
                          .toList());
    filter.setStopProcessing(rule.stop());
    return filter;
  }

  /**
   * How many mails already in the inbox a filter matches.
   *
   * @param username the user
   * @param filter the filter, its kind set
   * @return the count without its sample, or null when it can't be read
   */
  private FilterPreview preview(String username, EmailFilter filter) {
    try {
      FilterPreview preview = emailFilterService.preview(username, null, filter);
      return new FilterPreview(preview.total(), preview.scanned(), List.of(), preview.notPreviewable(), preview.approximate());
    } catch (ObjectNotFoundException | IllegalAccessException | RuntimeException e) {
      LOG.debug("A mail filter's matches in the inbox of user {} can't be counted: {}", username, e.getMessage());
      return null;
    }
  }

  /**
   * @param filter a filter
   * @param names the user's folders and categories
   * @return it as the assistant and the card read it
   */
  private static MailFilterModel toModel(EmailFilter filter, MailFilterNames names) {
    boolean server = EmailFilter.KIND_SERVER.equals(filter.getKind());
    String filterId = filter.getId() == null ? null : EXO_PREFIX + filter.getId();
    if (server) {
      filterId = filter.getServerRuleRef() == null ? null : SERVER_PREFIX + filter.getServerRuleRef();
    }
    List<FilterAction> all = filter.getActions() == null ? List.of() : filter.getActions();
    FilterAction assistant = all.stream().filter(action -> FilterAction.AGENT.equals(action.type())).findFirst().orElse(null);
    List<ServerRule.Condition> conditions = filter.getConditions() == null ? List.of() : filter.getConditions();
    return new MailFilterModel(filterId,
                               revision(filter),
                               filter.getName(),
                               filter.isEnabled(),
                               filter.isMatchAll(),
                               conditions.stream().map(names::condition).toList(),
                               all.stream().filter(action -> action != assistant).map(names::action).toList(),
                               assistant == null ? null : assistant.instruction(),
                               assistant == null ? null : assistant.outputs(),
                               assistant == null ? null : assistant.suggestActions(),
                               filter.isStopProcessing(),
                               server ? ON_MAIL_SERVER : ON_EXO,
                               server || filter.getId() == null ? null : filter.getMatchCount(),
                               filter.getLastError() == null ? null : MESSAGES.getOrDefault(filter.getLastError(), FAILED_FILTER),
                               filter.isProvided() ? Boolean.TRUE : null);
  }

  /**
   * What a filter does, as a short digest: its name, conditions, actions and options, not
   * whether it is on.
   *
   * @param filter the filter
   * @return the digest
   */
  static String revision(EmailFilter filter) {
    List<Object> content = new ArrayList<>(Arrays.asList(filter.getName(), filter.isMatchAll(), filter.isStopProcessing()));
    if (filter.getConditions() != null) {
      filter.getConditions()
            .forEach(condition -> content.add(Arrays.asList(condition.field(),
                                                            condition.operator(),
                                                            condition.header(),
                                                            condition.value())));
    }
    if (filter.getActions() != null) {
      filter.getActions()
            .forEach(action -> content.add(Arrays.asList(action.type(),
                                                         action.folderKey(),
                                                         action.categoryId(),
                                                         action.instruction(),
                                                         action.outputs(),
                                                         action.destination(),
                                                         action.suggestActions(),
                                                         action.agentNameId())));
    }
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256")
                                   .digest(JsonUtils.toJsonString(content).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest, 0, 6);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is missing from the JVM", e);
    }
  }

  /**
   * The user's folders and categories by name.
   *
   * @param username the user
   * @return the names
   */
  private MailFilterNames names(String username) {
    Map<String, String> folders = new LinkedHashMap<>();
    folders.put(MailFolder.ARCHIVE, ARCHIVE_NAME);
    folders.putAll(folderLabels(ownFolders(username)));
    Map<Long, String> categories = new LinkedHashMap<>();
    Map<Long, String> keys = new LinkedHashMap<>();
    List<EmailCategory> available = emailBoxService.getAvailableEmailCategories(username, emailFilterService.seedLocale(username));
    for (EmailCategory category : available == null ? List.<EmailCategory> of() : available) {
      categories.put(category.getId(), category.getName());
      keys.put(category.getId(), category.getNameId());
    }
    return new MailFilterNames(folders, categories, keys);
  }

  /**
   * Words a refusal of the filters' services.
   *
   * @param e the refusal
   * @return the refusal in words; a failure that is none of theirs is logged, its cause
   *         never told to the assistant
   */
  private static MailFilterRefusedException refusal(Exception e) {
    if (e instanceof MailFilterRefusedException refused) {
      return refused;
    }
    String code = StringUtils.defaultString(e.getMessage());
    String message = MESSAGES.get(code);
    if (message == null && e instanceof ServerRuleUnavailableException) {
      message = SERVER_UNREAD;
    } else if (message == null && e instanceof ServerRuleConflictException) {
      message = "The filters on the user's mail server were changed by another program, so eXo doesn't write over them. "
          + "The user opens Email filters in their mail settings to settle it.";
    } else if (message == null && e instanceof ServerRuleUnsupportedException) {
      message = "The user's mail server can't run this filter. Suggest other conditions or actions.";
    }
    if (message == null && !code.startsWith("emailConnector.")) {
      LOG.warn("A change or a read of mail filters asked by an assistant failed", e);
      message = FAILED;
    }
    return new MailFilterRefusedException(message == null ? "The filter is refused as it is. The user can create or change it in "
        + "their mail settings, under Email filters." : message, e);
  }

  /**
   * @param value a code as the assistant sent it
   * @return it upper-case, never null
   */
  private static String upper(String value) {
    return StringUtils.defaultString(value).trim().toUpperCase(Locale.ROOT);
  }

  /**
   * @param field a condition's field
   * @return the operators it takes and what its value is, for a refusal
   */
  private static String operators(String field) {
    String text = String.join(", ", ServerRule.TEXT_OPERATORS);
    if (ServerRule.FLAG_FIELDS.contains(field) || FilterConditionEvaluator.HAS_ATTACHMENT.equals(field)) {
      return "IS_TRUE and IS_FALSE, without a value";
    } else if (ServerRule.MESSAGE_SIZE.equals(field)) {
      return "GT and LT, with a whole number of kilobytes as its value";
    } else if (FilterConditionEvaluator.CATEGORY.equals(field)) {
      return ServerRule.EQUALS_OPERATOR + ", with a category's name as its value";
    } else if (ServerRule.ADDRESS_FIELDS.contains(field)) {
      return text + " and MATCHES_DOMAIN, with a value on one line";
    } else if (ServerRule.HEADER.equals(field)) {
      return text + ", with the header's name in header and a value on one line";
    }
    return text + ", with a value on one line";
  }

  /**
   * @return the services' codes and their words
   */
  private static Map<String, String> messages() {
    Map<String, String> messages = new LinkedHashMap<>();
    messages.put(EmailFilterService.DISABLED, "Mail filters are switched off on this platform by the administrator. Tell the user.");
    messages.put(EmailFilterService.UNREADABLE, "eXo can't read this filter any more. The user deletes it, then creates it again.");
    messages.put(EmailServerRuleService.NOT_CONNECTED,
                 "The user has no mailbox connected, so no mail filter. They connect one in their mail settings.");
    messages.put(EmailServerRuleService.NOT_ALLOWED, "The user may no longer use this mail connection. They ask their administrator.");
    messages.put(EmailServerRuleService.OWN_MAILBOX_ONLY, "Mail filters are for the user's own mailbox only.");
    messages.put(EmailServerRuleService.CONSENT_REQUIRED,
                 "This filter runs on the user's mail server, and they haven't agreed yet that eXo manages filters there. Call "
                     + "again: the approval card asks for their agreement.");
    messages.put(EmailServerRuleService.FOLDER_NOT_MIRRORED,
                 "eXo doesn't follow this folder yet: the user turns its sync on in the Email app first.");
    messages.put(EmailServerRuleService.FOLDER_UNRESOLVED, "The folder is no longer in the user's mailbox: ask for another one.");
    messages.put(EmailFolderService.UNKNOWN_FOLDER_MESSAGE, "The folder is no longer in the user's mailbox: ask for another one.");
    messages.put(EmailFilterService.UNKNOWN_CATEGORY, "The category is not one of the user's: ask for another one.");
    messages.put(EmailFilterService.TOO_MANY,
                 "The user already has " + EmailFilterService.MAX_FILTERS + " filters, the most allowed: one must be deleted first.");
    messages.put(EmailFilterService.PROVIDED,
                 "This filter is provided by the platform and can't be deleted. Offer to turn it off instead.");
    messages.put(EmailFilterService.NOT_FOUND, "This filter no longer exists: read the list again.");
    messages.put(EmailFilterService.INVALID_AGENT, "assistant_instruction or assistant_outputs is not valid.");
    messages.put(ServerRule.INVALID_NAME, "name is not valid: one line, at most " + ServerRule.MAX_NAME_LENGTH + " characters.");
    messages.put(ServerRule.INVALID_CONDITION,
                 "These conditions don't work together: at most " + ServerRule.MAX_CONDITIONS + "; MESSAGE_SIZE only on a mail "
                     + "server that runs filters, never with BODY, SUBJECT_OR_BODY, HAS_ATTACHMENT or CATEGORY; and HEADER never "
                     + "with CATEGORY.");
    messages.put(ServerRule.INVALID_ACTION,
                 "These actions don't work together: each type at most once, and only one of MOVE_TO_FOLDER, MARK_JUNK and DELETE.");
    messages.put(EmailForwardingService.SERVER_ONLY,
                 "Only the user's mail server forwards, and it can't run this filter whole. Leave out ADD_CATEGORY, NOTIFY, the "
                     + "assistant and the conditions BODY, SUBJECT_OR_BODY, HAS_ATTACHMENT and CATEGORY; if it still fails, their "
                     + "server doesn't forward from a filter.");
    messages.put(ForwardingGuard.DISABLED, "Forwarding is switched off by the administrator. Tell the user.");
    messages.put(ForwardingGuard.DOMAIN_NOT_ALLOWED, "The administrator doesn't allow forwarding to this address's domain. Tell the user.");
    messages.put(ForwardingGuard.NOT_CONFIRMED,
                 "This address is not confirmed for forwarding. The user confirms it in their mail settings first; you can't do it.");
    messages.put(ForwardingGuard.OWN_ADDRESS, "This is the user's own address: a copy can't be forwarded to it.");
    return Map.copyOf(messages);
  }

}

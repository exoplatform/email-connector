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
package org.exoplatform.emailConnector.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.emailConnector.exception.MailFilterOutdatedException;
import org.exoplatform.emailConnector.exception.MailFilterRefusedException;
import org.exoplatform.emailConnector.exception.ServerRuleConflictException;
import org.exoplatform.emailConnector.exception.ServerRuleUnavailableException;
import org.exoplatform.emailConnector.model.EmailCategory;
import org.exoplatform.emailConnector.model.EmailFilter;
import org.exoplatform.emailConnector.model.EmailFolder;
import org.exoplatform.emailConnector.model.FilterAction;
import org.exoplatform.emailConnector.model.FilterPreview;
import org.exoplatform.emailConnector.model.MailFilterActionModel;
import org.exoplatform.emailConnector.model.MailFilterCard;
import org.exoplatform.emailConnector.model.MailFilterListModel;
import org.exoplatform.emailConnector.model.MailFilterModel;
import org.exoplatform.emailConnector.model.MailFilterRequest;
import org.exoplatform.emailConnector.model.MailFolder;
import org.exoplatform.emailConnector.model.ServerRule;
import org.exoplatform.emailConnector.model.ServerRulesSettings;
import org.exoplatform.emailConnector.service.rules.ForwardingGuard;

/**
 * The changes of mail filters an assistant asks for (EXO-98315): what the card shows is
 * what the change does, and each refusal says what to send or say.
 */
@ExtendWith(MockitoExtension.class)
public class EmailFilterRequestServiceTest {

  private static final String      USERNAME = "alice";

  @Mock
  private EmailFilterService       emailFilterService;

  @Mock
  private EmailServerRuleService   emailServerRuleService;

  @Mock
  private EmailFolderService       emailFolderService;

  @Mock
  private EmailBoxService          emailBoxService;

  @InjectMocks
  private EmailFilterRequestService service;

  private final List<EmailFilter>  own      = new ArrayList<>();

  private final List<ServerRule>   rules    = new ArrayList<>();

  /** The kind the filters' service would run a filter as. */
  private String                   kind     = EmailFilter.KIND_EXO;

  /**
   * A connected user with folders, categories and no filter.
   *
   * @throws Exception never
   */
  @BeforeEach
  void setUp() throws Exception {
    lenient().when(emailFilterService.seedLocale(USERNAME)).thenReturn(Locale.ENGLISH);
    lenient().when(emailFilterService.readFilters(USERNAME)).thenReturn(own);
    lenient().when(emailFilterService.plan(eq(USERNAME), any(), anyBoolean())).thenAnswer(invocation -> {
      EmailFilter input = invocation.getArgument(1);
      EmailFilter planned = new EmailFilter();
      planned.setName(input.getName());
      planned.setEnabled(input.isEnabled());
      planned.setMatchAll(input.isMatchAll());
      planned.setStopProcessing(input.isStopProcessing());
      planned.setConditions(input.getConditions());
      planned.setActions(input.getActions());
      planned.setKind(kind);
      return planned;
    });
    lenient().when(emailFilterService.saveRouted(any(), any(), any(), any(), any(), anyBoolean(), anyBoolean()))
             .thenAnswer(invocation -> invocation.getArgument(2));
    lenient().when(emailFilterService.turnOffFilter(any(), anyLong())).thenReturn(filter(11, "Bills"));
    ServerRulesSettings settings = new ServerRulesSettings();
    settings.setRules(rules);
    lenient().when(emailServerRuleService.getServerRules(USERNAME, null)).thenReturn(settings);
    lenient().when(emailServerRuleService.hasConsented(USERNAME)).thenReturn(true);
    lenient().when(emailFolderService.getFolders(USERNAME))
             .thenReturn(List.of(folder(1, "Invoices", "INBOX/Invoices", true),
                                 folder(2, "Acme", "Clients/Acme", true),
                                 folder(3, "Acme", "Old/Acme", true),
                                 folder(4, "Quiet", "Quiet", false)));
    lenient().when(emailBoxService.getAvailableEmailCategories(USERNAME, Locale.ENGLISH))
             .thenReturn(List.of(new EmailCategory(7, "Important", "emailImportantCategory", null)));
  }

  /**
   * A filter is saved with the folder and the category the user named, under the filters'
   * own save, never overwriting what another program wrote on the server.
   *
   * @throws Exception never
   */
  @Test
  void createsTheFilterWithItsFolderAndCategoryByName() throws Exception {
    Map<String, Object> arguments = creation("Bills",
                                             List.of(Map.of("field", "from", "operator", "matches_domain", "value", "acme.com")),
                                             List.of(Map.of("type", "move_to_folder", "folder", "invoices"),
                                                     Map.of("type", "ADD_CATEGORY", "category", "important")));

    MailFilterModel created = service.apply(MailFilterRequest.CREATE, USERNAME, MailFilterRequest.of(arguments));

    ArgumentCaptor<EmailFilter> saved = ArgumentCaptor.forClass(EmailFilter.class);
    verify(emailFilterService).saveRouted(eq(USERNAME), isNull(), saved.capture(), isNull(), isNull(), eq(false), eq(false));
    assertEquals("Bills", saved.getValue().getName());
    assertTrue(saved.getValue().isEnabled());
    assertTrue(saved.getValue().isMatchAll());
    assertEquals(new ServerRule.Condition("FROM", "MATCHES_DOMAIN", null, "acme.com"), saved.getValue().getConditions().get(0));
    assertEquals(folder(1, "", "", true).getKey(), saved.getValue().getActions().get(0).folderKey());
    assertEquals(7L, saved.getValue().getActions().get(1).categoryId());
    assertEquals("Invoices", created.actions().get(0).folder());
    assertEquals("Important", created.actions().get(1).category());
  }

  /**
   * The assistant that runs is the administrator's, whatever the call says; its answer
   * writes a note unless more is asked.
   */
  @Test
  void anAssistantsInstructionRunsTheAdministratorsAssistant() {
    Map<String, Object> arguments = creation("Replies", from("boss@acme.com"), List.of());
    arguments.put("assistant_instruction", "Prepare a short reply");
    arguments.put("agent_name_id", "OTHER");

    MailFilterCard card = service.card(MailFilterRequest.CREATE, USERNAME, MailFilterRequest.of(arguments));

    assertEquals("Prepare a short reply", card.filter().assistantInstruction());
    assertEquals(List.of("NOTE"), card.filter().assistantOutputs());
    assertEquals(Boolean.FALSE, card.filter().assistantSuggestsActions());
    ArgumentCaptor<EmailFilter> planned = ArgumentCaptor.forClass(EmailFilter.class);
    try {
      verify(emailFilterService).plan(eq(USERNAME), planned.capture(), eq(false));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    assertEquals(EmailFilterService.SEED_AGENT_MARKER, planned.getValue().getActions().get(0).agentNameId());
  }

  /**
   * What is missing or unknown is refused by the argument at fault, before anything is
   * planned or saved.
   *
   * @throws Exception never
   */
  @Test
  void refusesWhatItCannotRead() throws Exception {
    List<Map<String, Object>> acme = from("acme");
    List<Map<String, Object>> star = List.of(Map.of("type", "STAR"));
    assertRefused(creation(" ", acme, star), "name is missing");
    assertRefused(creation("A", List.of(), star), "conditions is empty");
    assertRefused(creation("A", acme, List.of()), "does nothing");
    assertRefused(creation("A", List.of(Map.of("field", "SENDER", "operator", "EQUALS", "value", "x")), star), "conditions[0].field");
    assertRefused(creation("A", List.of(Map.of("field", "FROM", "operator", "GT", "value", "x")), star), "conditions[0] is not valid");
    assertRefused(creation("A", List.of(Map.of("field", "CATEGORY", "operator", "EQUALS", "value", "Nope")), star),
                  "Categories: Important");
    assertRefused(creation("A", acme, List.of(Map.of("type", "AGENT"))), "actions[0].type");
    assertRefused(creation("A", acme, List.of(Map.of("type", "MOVE_TO_FOLDER", "folder", "Nope"))), "Folders: Archive, Invoices, Clients/Acme, Old/Acme.");
    assertRefused(creation("A", acme, List.of(Map.of("type", "MOVE_TO_FOLDER", "folder", "Acme"))), "Clients/Acme, Old/Acme");
    assertRefused(creation("A", acme, List.of(Map.of("type", "MOVE_TO_FOLDER", "folder", "Quiet"))), "turns its sync on");
    assertRefused(creation("A", acme, List.of(Map.of("type", "ADD_CATEGORY", "category", "Nope"))), "actions[0].category");
    assertRefused(creation("A", acme, List.of(Map.of("type", "FORWARD"))), "actions[0].address");
    Map<String, Object> outputs = creation("A", acme, star);
    outputs.put("assistant_outputs", List.of("NOTE"));
    assertRefused(outputs, "need assistant_instruction");
    Map<String, Object> unknown = creation("A", acme, star);
    unknown.put("assistant_instruction", "Read it");
    unknown.put("assistant_outputs", List.of("SEND"));
    assertRefused(unknown, "assistant_outputs holds an unknown value");
    verify(emailFilterService, never()).plan(any(), any(), anyBoolean());
    verify(emailFilterService, never()).saveRouted(any(), any(), any(), any(), any(), anyBoolean(), anyBoolean());
  }

  /**
   * A folder two parents hold is found by its full name, and the archive by its own.
   */
  @Test
  void aFolderIsFoundByItsFullNameAndTheArchiveByItsOwn() {
    assertEquals("Old/Acme", folderShownFor("Old/Acme"), "the card says which of the two");
    assertEquals("Archive", folderShownFor("archive"));
    ArgumentCaptor<EmailFilter> planned = ArgumentCaptor.forClass(EmailFilter.class);
    try {
      verify(emailFilterService, org.mockito.Mockito.times(2)).plan(eq(USERNAME), planned.capture(), eq(false));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    assertEquals(folder(3, "", "", true).getKey(), planned.getAllValues().get(0).getActions().get(0).folderKey());
    assertEquals(MailFolder.ARCHIVE, planned.getAllValues().get(1).getActions().get(0).folderKey());
  }

  /**
   * A name a filter has, in eXo or on the mail server, is refused: a call run twice never
   * creates the filter twice.
   */
  @Test
  void refusesANameAFilterHas() {
    own.add(filter(11, "Bills"));
    rules.add(rule("r1", "Travel"));
    List<Map<String, Object>> star = List.of(Map.of("type", "STAR"));
    assertRefused(creation("bills", from("acme"), star), "already has a filter with this name");
    assertRefused(creation("TRAVEL", from("acme"), star), "already has a filter with this name");
  }

  /**
   * An address the forwarding checks refuse is refused before the card, in words, even
   * for a filter created turned off.
   *
   * @throws Exception never
   */
  @Test
  void refusesAnAddressNotConfirmed() throws Exception {
    doThrow(new IllegalAccessException(ForwardingGuard.NOT_CONFIRMED)).when(emailFilterService).plan(any(), any(), anyBoolean());
    Map<String, Object> arguments = creation("Copy", from("acme"), List.of(Map.of("type", "FORWARD", "address", "bob@other.org")));
    arguments.put("enabled", false);
    assertRefused(arguments, "not confirmed for forwarding");
  }

  /**
   * The agreement on the server's filters is asked on the card, once, and only the card's
   * own request records it: the assistant's call is refused without it, whatever it sends,
   * and never gives it.
   *
   * @throws Exception never
   */
  @Test
  void theAgreementIsAskedOnTheCardOnceAndNeverGivenByTheCall() throws Exception {
    kind = EmailFilter.KIND_SERVER;
    when(emailServerRuleService.hasConsented(USERNAME)).thenReturn(false);
    Map<String, Object> arguments = creation("Bills", from("acme"), List.of(Map.of("type", "STAR")));
    arguments.put("mail_server_agreement", true);
    MailFilterRequest request = MailFilterRequest.of(arguments);

    service.check(MailFilterRequest.CREATE, USERNAME, request);
    assertTrue(service.card(MailFilterRequest.CREATE, USERNAME, request).agreementAsked());
    MailFilterRefusedException refused = assertThrows(MailFilterRefusedException.class,
                                                      () -> service.apply(MailFilterRequest.CREATE, USERNAME, request));
    assertTrue(refused.getMessage().contains("haven't agreed yet"), refused.getMessage());
    verify(emailFilterService, never()).saveRouted(any(), any(), any(), any(), any(), anyBoolean(), anyBoolean());
    verify(emailServerRuleService, never()).recordConsent(any());

    service.agree(MailFilterRequest.CREATE, USERNAME, request);
    verify(emailServerRuleService).recordConsent(USERNAME);

    when(emailServerRuleService.hasConsented(USERNAME)).thenReturn(true);
    assertFalse(service.card(MailFilterRequest.CREATE, USERNAME, request).agreementAsked());
    service.apply(MailFilterRequest.CREATE, USERNAME, request);
    verify(emailFilterService).saveRouted(eq(USERNAME), isNull(), any(), isNull(), isNull(), eq(false), eq(false));
    service.agree(MailFilterRequest.CREATE, USERNAME, request);
    verify(emailServerRuleService).recordConsent(any());
  }

  /**
   * No agreement is recorded for a change that would be refused, nor for a filter eXo runs
   * itself.
   */
  @Test
  void noAgreementIsRecordedForARefusedChangeOrAFilterOfEXo() {
    lenient().when(emailServerRuleService.hasConsented(USERNAME)).thenReturn(false);
    MailFilterRequest own = MailFilterRequest.of(creation("Bills", from("acme"), List.of(Map.of("type", "STAR"))));
    service.agree(MailFilterRequest.CREATE, USERNAME, own);

    kind = EmailFilter.KIND_SERVER;
    MailFilterRequest refused = MailFilterRequest.of(creation("Bills", List.of(), List.of(Map.of("type", "STAR"))));
    assertThrows(MailFilterRefusedException.class, () -> service.agree(MailFilterRequest.CREATE, USERNAME, refused));
    verify(emailServerRuleService, never()).recordConsent(any());
  }

  /**
   * A filter changed, deleted or already in the state asked is told apart from the other
   * refusals: the card says so.
   */
  @Test
  void aFilterNoLongerAsItWasReadIsToldApart() {
    EmailFilter filter = filter(11, "Bills");
    own.add(filter);
    String revision = EmailFilterRequestService.revision(filter);
    Map<String, Object> arguments = new HashMap<>(Map.of("filter_id", "exo:11", "revision", revision, "name", "Bills"));
    arguments.put("enabled", filter.isEnabled());
    MailFilterRequest already = MailFilterRequest.of(arguments);
    assertThrows(MailFilterOutdatedException.class, () -> service.card(MailFilterRequest.SET_ENABLED, USERNAME, already));

    MailFilterRequest deletion = MailFilterRequest.of(Map.of("filter_id", "exo:11", "revision", revision, "name", "Bills"));
    service.card(MailFilterRequest.DELETE, USERNAME, deletion);
    filter.setName("Bills, renamed");
    assertThrows(MailFilterOutdatedException.class, () -> service.card(MailFilterRequest.DELETE, USERNAME, deletion));
    own.clear();
    assertThrows(MailFilterOutdatedException.class, () -> service.card(MailFilterRequest.DELETE, USERNAME, deletion));
  }

  /**
   * A change names the filter as it was read: another id, name or revision is refused,
   * and a revision moves with what the filter does, not with whether it is on.
   */
  @Test
  void aChangeIsMadeOnlyOnTheFilterAsItWasRead() {
    EmailFilter filter = filter(11, "Bills");
    own.add(filter);
    String revision = EmailFilterRequestService.revision(filter);
    assertRefused(MailFilterRequest.DELETE, change("exo:12", revision, "Bills", null), "filter_id names none");
    assertRefused(MailFilterRequest.DELETE, change("exo:11", revision, "Other", null), "revision or name");
    assertRefused(MailFilterRequest.DELETE, change("exo:11", "0", "Bills", null), "revision or name");

    filter.setEnabled(false);
    assertEquals(revision, EmailFilterRequestService.revision(filter));
    filter.setActions(List.of(action(FilterAction.DELETE)));
    assertNotEquals(revision, EmailFilterRequestService.revision(filter));
    assertRefused(MailFilterRequest.DELETE, change("exo:11", revision, "Bills", null), "revision or name");
  }

  /**
   * Turning a filter off keeps it where it is, and asks nothing of its forward: nothing
   * keeps a user from stopping a filter.
   *
   * @throws Exception never
   */
  @Test
  void turningOffKeepsTheFilterWhereItIs() throws Exception {
    EmailFilter filter = filter(11, "Bills");
    own.add(filter);
    ServerRule rule = rule("r1", "Travel");
    rules.add(rule);
    String serverRevision = service.list(USERNAME).filters().get(0).revision();

    service.apply(MailFilterRequest.SET_ENABLED,
                  USERNAME,
                  change("exo:11", EmailFilterRequestService.revision(filter), "Bills", false));
    service.apply(MailFilterRequest.SET_ENABLED, USERNAME, change("server:r1", serverRevision, "Travel", false));

    verify(emailFilterService).turnOffFilter(USERNAME, 11L);
    verify(emailServerRuleService).turnOffRule(USERNAME, "r1");
    verify(emailFilterService, never()).plan(any(), any(), anyBoolean());
    verify(emailFilterService, never()).saveRouted(any(), any(), any(), any(), any(), anyBoolean(), anyBoolean());
  }

  /**
   * Turning a filter on checks it whole and saves it from where it is; one already in
   * the state asked for is said so.
   *
   * @throws Exception never
   */
  @Test
  void turningOnChecksTheWholeFilter() throws Exception {
    EmailFilter filter = filter(11, "Bills");
    filter.setEnabled(false);
    own.add(filter);
    String revision = EmailFilterRequestService.revision(filter);
    assertRefused(MailFilterRequest.SET_ENABLED, change("exo:11", revision, "Bills", false), "already off");
    assertRefused(MailFilterRequest.SET_ENABLED, change("exo:11", revision, "Bills", null), "enabled is missing");

    MailFilterModel saved = service.apply(MailFilterRequest.SET_ENABLED, USERNAME, change("exo:11", revision, "Bills", true));

    assertTrue(saved.enabled());
    assertEquals("exo:11", saved.filterId());
    verify(emailFilterService).plan(eq(USERNAME), any(), eq(false));
    verify(emailFilterService).saveRouted(eq(USERNAME), isNull(), any(), isNull(), eq(11L), eq(false), eq(false));
  }

  /**
   * A filter is deleted where it is; the one the product provides is not, and the
   * refusal offers to turn it off.
   *
   * @throws Exception never
   */
  @Test
  void deletesAFilterButNotTheProvidedOne() throws Exception {
    EmailFilter filter = filter(11, "Bills");
    EmailFilter provided = filter(12, "Important mail");
    provided.setProvided(true);
    own.addAll(List.of(filter, provided));
    rules.add(rule("r1", "Travel"));
    String serverRevision = service.list(USERNAME).filters().get(0).revision();

    service.apply(MailFilterRequest.DELETE, USERNAME, change("exo:11", EmailFilterRequestService.revision(filter), "Bills", null));
    service.apply(MailFilterRequest.DELETE, USERNAME, change("server:r1", serverRevision, "Travel", null));
    assertRefused(MailFilterRequest.DELETE,
                  change("exo:12", EmailFilterRequestService.revision(provided), "Important mail", null),
                  "Offer to turn it off");

    verify(emailFilterService).deleteFilter(USERNAME, null, 11L, false);
    verify(emailServerRuleService).deleteRule(USERNAME, null, "r1", false);
    verify(emailFilterService, never()).deleteFilter(USERNAME, null, 12L, false);
  }

  /**
   * The list holds both kinds and says when the mail server's are missing; a filter's
   * server half is not listed as a filter.
   *
   * @throws Exception never
   */
  @Test
  void listsBothKindsAndSaysWhatIsMissing() throws Exception {
    own.add(filter(11, "Bills"));
    rules.add(rule("r1", "Travel"));
    MailFilterListModel list = service.list(USERNAME);
    assertEquals(List.of("server:r1", "exo:11"), list.filters().stream().map(MailFilterModel::filterId).toList());
    assertEquals(List.of("Archive", "Invoices", "Clients/Acme", "Old/Acme"), list.folders());
    assertEquals(List.of("Important"), list.categories());
    assertNull(list.note());

    rules.add(new ServerRule("r2",
                             "Bills (server half)",
                             true,
                             true,
                             List.of(new ServerRule.Condition("FROM", "CONTAINS", null, "acme")),
                             List.of(new ServerRule.Action(ServerRule.TAG, null, null, "exo", null)),
                             false));
    assertEquals(2, service.list(USERNAME).filters().size());

    when(emailServerRuleService.getServerRules(USERNAME, null)).thenThrow(new ServerRuleUnavailableException("emailConnector.absence.serverUnreachable"));
    list = service.list(USERNAME);
    assertEquals(List.of("exo:11"), list.filters().stream().map(MailFilterModel::filterId).toList());
    assertTrue(list.note().contains("missing from this list"));
    assertRefused(MailFilterRequest.DELETE, change("server:r1", "0", "Travel", null), "can't be used right now");
  }

  /**
   * Where eXo manages no filter on the mail server, the user's eXo filters are listed as
   * the whole list, and stay changeable.
   *
   * @throws Exception never
   */
  @Test
  void aSiteThatManagesNoServerFilterListsTheOthers() throws Exception {
    EmailFilter filter = filter(11, "Bills");
    own.add(filter);
    when(emailServerRuleService.getServerRules(USERNAME, null)).thenThrow(new ObjectNotFoundException(EmailServerRuleService.DISABLED));
    MailFilterListModel list = service.list(USERNAME);
    assertEquals(1, list.filters().size());
    assertNull(list.note());
    service.apply(MailFilterRequest.DELETE, USERNAME, change("exo:11", EmailFilterRequestService.revision(filter), "Bills", null));
    verify(emailFilterService).deleteFilter(USERNAME, null, 11L, false);
  }

  /**
   * The limits of the filter page hold before the card: the number of eXo filters, which
   * a filter of the mail server doesn't count in, and the instruction's length.
   */
  @Test
  void theFilterPagesLimitsHoldBeforeTheCard() {
    for (int i = 0; i < EmailFilterService.MAX_FILTERS; i++) {
      own.add(filter(100 + i, "Filter " + i));
    }
    List<Map<String, Object>> star = List.of(Map.of("type", "STAR"));
    MailFilterRequest request = MailFilterRequest.of(creation("One more", from("acme"), star));
    assertThrows(MailFilterRefusedException.class, () -> service.check(MailFilterRequest.CREATE, USERNAME, request));
    kind = EmailFilter.KIND_SERVER;
    service.check(MailFilterRequest.CREATE, USERNAME, request);

    Map<String, Object> arguments = creation("Long", from("acme"), List.of());
    arguments.put("assistant_instruction", "x".repeat(EmailFilterService.MAX_INSTRUCTION_LENGTH + 1));
    assertRefused(arguments, "assistant_instruction is too long");
  }

  /**
   * The card counts the matches of a filter that will run, without any mail's sender or
   * subject, and shows without the count when it can't be read.
   *
   * @throws Exception never
   */
  @Test
  void theCardCountsMatchesWithoutShowingAnyMail() throws Exception {
    Map<String, Object> arguments = creation("Bills", from("acme"), List.of(Map.of("type", "STAR")));
    when(emailFilterService.preview(eq(USERNAME), isNull(), any())).thenReturn(new FilterPreview(3,
                                                                                                 100,
                                                                                                 List.of(new FilterPreview.Row(1L, "Salary", "hr@acme.com", 1L)),
                                                                                                 List.of(),
                                                                                                 false))
                                                                  .thenThrow(new IllegalStateException("down"));
    MailFilterCard card = service.card(MailFilterRequest.CREATE, USERNAME, MailFilterRequest.of(arguments));
    assertEquals(3, card.preview().total());
    assertTrue(card.preview().sample().isEmpty());
    assertNull(service.card(MailFilterRequest.CREATE, USERNAME, MailFilterRequest.of(arguments)).preview());
  }

  /**
   * Filters another program changed on the server are never overwritten: the user is sent
   * to their settings.
   *
   * @throws Exception never
   */
  @Test
  void aConflictOnTheServerIsLeftToTheUser() throws Exception {
    doThrow(new ServerRuleConflictException("emailConnector.rules.conflict", "other")).when(emailFilterService)
                                                                                     .saveRouted(any(), any(), any(), any(), any(),
                                                                                                 anyBoolean(), anyBoolean());
    MailFilterRequest request = MailFilterRequest.of(creation("Bills", from("acme"), List.of(Map.of("type", "STAR"))));
    MailFilterRefusedException e = assertThrows(MailFilterRefusedException.class,
                                                () -> service.apply(MailFilterRequest.CREATE, USERNAME, request));
    assertFalse(e.getMessage().contains("emailConnector."), e.getMessage());
  }

  /**
   * The card, which gets the names as sent, and the call, which gets them folded, read the
   * same change; an argument given under two names, or a flag that is neither true nor
   * false, is refused, since each side could read another value.
   */
  @Test
  void theCardAndTheCallReadTheSameChange() {
    MailFilterRequest sent = MailFilterRequest.of(Map.of("filter_id", " exo:1", "match_all", false, "stop_processing", "true"));
    MailFilterRequest received = MailFilterRequest.of(Map.of("filterId", " exo:1", "matchAll", false, "stopProcessing", true));
    assertEquals(sent, received);
    assertEquals("exo:1", sent.filterId());
    assertFalse(sent.matchAll());
    assertTrue(sent.stopProcessing());
    assertNull(sent.enabled());
    assertEquals("Invoices", new MailFilterActionModel("MOVE_TO_FOLDER", " Invoices", null, null).folder());
    for (Map<String, Object> twice : List.<Map<String, Object>> of(Map.of("enabled_", true, "enabled", false),
                                                                   Map.of("actions_", List.of(), "actions", List.of()),
                                                                   Map.of("assistantInstruction", "X", "assistant_instruction", "Y"))) {
      MailFilterRefusedException e = assertThrows(MailFilterRefusedException.class, () -> MailFilterRequest.of(twice));
      assertTrue(e.getMessage().contains("given twice"), e.getMessage());
    }
    for (Map<String, Object> converted : List.<Map<String, Object>> of(Map.of("actions_", "[{\"type\":\"DELETE\"}]"),
                                                                       Map.of("actions", List.of("{\"type\":\"DELETE\"}")),
                                                                       Map.of("conditions", Map.of("field", "FROM")),
                                                                       Map.of("assistantOutputs", "[\"DRAFT_REPLY\"]"),
                                                                       Map.of("assistant_instruction", List.of("Reply")),
                                                                       Map.of("actions", List.of(Map.of("type", List.of("DELETE")))))) {
      assertThrows(MailFilterRefusedException.class, () -> MailFilterRequest.of(converted), converted.toString());
    }
    for (Object rounded : List.of(20.0, (1L << 53), new BigInteger("12345678901234567890"))) {
      Map<String, Object> condition = Map.of("conditions", List.of(Map.of("field", "SUBJECT", "value", rounded)));
      assertThrows(MailFilterRefusedException.class, () -> MailFilterRequest.of(condition), rounded.toString());
    }
    for (Object kept : List.of(2048, (1L << 53) - 1)) {
      assertEquals(kept.toString(),
                   MailFilterRequest.of(Map.of("conditions", List.of(Map.of("value", kept)))).conditions().get(0).value());
    }
    assertEquals("One\n\nTwo\n\nThree\nFour",
                 MailFilterRequest.of(Map.of("assistantInstruction", "One\n\n \n\t\n\nTwo\n\nThree\nFour")).assistantInstruction());
    assertEquals("One Two\n        Three",
                 MailFilterRequest.of(Map.of("assistantInstruction", "One" + "\u00A0".repeat(300) + "Two\n        Three")).assistantInstruction());
    for (Object unclear : List.of(1, "yes")) {
      Map<String, Object> arguments = Map.of("enabled", unclear);
      assertThrows(MailFilterRefusedException.class, () -> MailFilterRequest.of(arguments));
    }
  }

  /**
   * The mailbox's archive and the user's own folder of that name never read alike.
   */
  @Test
  void aFolderCalledArchiveIsToldFromTheArchive() {
    when(emailFolderService.getFolders(USERNAME)).thenReturn(List.of(folder(7, "Archive", "Archive", true),
                                                                     folder(9, "archive", "archive", true),
                                                                     folder(8, "Archive", "Old/Archive", true)));
    assertEquals("Archive", folderShownFor("Archive"));
    assertEquals("Archive (own folder)", folderShownFor("Archive (own folder)"));
    assertEquals("archive (own folder)", folderShownFor("archive (own folder)"));
    assertEquals("Old/Archive", folderShownFor("Old/Archive"));
  }

  /**
   * A new filter's texts all show on its card; the names of what the user has already are
   * found without their hidden characters, so that nothing keeps a filter from being
   * stopped or deleted.
   *
   * @throws Exception never
   */
  @Test
  void hiddenCharactersAreRefusedInANewTextOnly() throws Exception {
    List<Map<String, Object>> star = List.of(Map.of("type", "STAR"));
    assertRefused(creation("Bi\u200Blls", from("acme"), star), "don't show");
    assertRefused(creation("Bills", from("acme\uFE0F"), star), "don't show");
    Map<String, Object> asked = creation("Bills", from("acme"), List.of());
    asked.put("assistant_instruction", "Reply\u3164");
    assertRefused(asked, "don't show");

    assertRefused(creation("Bills", from("acme"), List.of(Map.of("type", "MOVE_TO_FOLDER", "folder", "acme"))), "several folders");
    for (int spaces : new int[] { 3, 9 }) {
      Map<String, Object> blank = creation("Bills", from("acme"), List.of());
      blank.put("assistant_instruction", "\u00A0".repeat(spaces));
      assertRefused(blank, "The filter does nothing");
      blank.put("actions", star);
      blank.put("assistant_suggests_actions", true);
      assertRefused(blank, "need assistant_instruction");
    }

    Map<String, Object> control = creation("Bills", from("acme"), List.of());
    control.put("assistant_instruction", "\u0001");
    assertRefused(control, "The filter does nothing");

    own.add(filter(12, "News\u200F"));
    assertRefused(creation("News", from("acme"), star), "already has a filter with this name");
    assertRefused(creation("\u0001News", from("acme"), star), "already has a filter with this name");
    assertEquals("Facture : 12",
                 service.card(MailFilterRequest.CREATE,
                              USERNAME,
                              MailFilterRequest.of(creation("Bills", from("Facture\u00A0:\u202F12"), star)))
                        .filter()
                        .conditions()
                        .get(0)
                        .value());
    Map<String, Object> category = Map.of("type", "ADD_CATEGORY", "category", "Impor\u200Btant");
    MailFilterModel shown = service.card(MailFilterRequest.CREATE,
                                         USERNAME,
                                         MailFilterRequest.of(creation("Bills",
                                                                       List.of(Map.of("field", "CATEGORY", "operator", "EQUALS", "value", "Impor\u200Btant")),
                                                                       List.of(category))))
                                   .filter();
    assertEquals("Important", shown.conditions().get(0).value());
    assertEquals("Important", shown.actions().get(0).category());
    when(emailFolderService.getFolders(USERNAME)).thenReturn(List.of(folder(5, "Bills", "Bills", true), folder(6, "Bi\u200Blls", "Bi\u200Blls", true)));
    assertRefused(creation("Pay", from("acme"), List.of(Map.of("type", "MOVE_TO_FOLDER", "folder", "Bills"))), "look the same");
    when(emailFolderService.getFolders(USERNAME)).thenReturn(List.of(folder(1, "In\u200Bvoices", "INBOX/In\u200Bvoices", true)));
    assertEquals("In\u200Bvoices", folderShownFor("In\u200Bvoices"));
    assertEquals("In\u200Bvoices", folderShownFor("Invoices"));

    for (String stored : List.of("Bills\u200F", "Bi\u200Blls", "\u3000Bills", "Bi\u00ADlls")) {
      own.clear();
      own.add(filter(11, stored));
      String revision = EmailFilterRequestService.revision(own.get(0));
      for (String sent : List.of(stored, "Bills")) {
        assertEquals(stored,
                     service.card(MailFilterRequest.SET_ENABLED, USERNAME, change("exo:11", revision, sent, false)).filter().name());
        own.get(0).setEnabled(true);
        service.card(MailFilterRequest.DELETE, USERNAME, change("exo:11", revision, sent, null));
      }
    }
  }

  /**
   * An assistant asked nothing, as the mail settings can save one, is still in what the
   * card reads: the card shows it.
   *
   * @throws Exception never
   */
  @Test
  void anAssistantAskedNothingIsStillOnTheCard() throws Exception {
    EmailFilter filter = filter(11, "Bills");
    filter.setActions(List.of(new FilterAction(FilterAction.AGENT, null, null, null, "", List.of("NOTE"), null, null, false)));
    own.add(filter);
    String card = new ObjectMapper().writeValueAsString(service.list(USERNAME).filters().get(0));
    assertTrue(card.contains("\"assistant_suggests_actions\":false"), card);
    filter.setActions(List.of(action("STAR")));
    card = new ObjectMapper().writeValueAsString(service.list(USERNAME).filters().get(0));
    assertFalse(card.contains("assistant_"), card);
  }

  /**
   * A server's filter whose folder is gone never names a folder that is there.
   *
   * @throws Exception never
   */
  @Test
  void aMissingFolderIsToldFromTheArchive() throws Exception {
    ServerRule files = new ServerRule("r1", "Old", true, true, rule("r1", "Old").conditions(),
                                      List.of(new ServerRule.Action(ServerRule.MOVE_TO_FOLDER, "CUSTOM:99", "Archive", null),
                                              new ServerRule.Action(ServerRule.STAR, null, null, null)), false);
    rules.add(files);
    assertEquals("Archive (missing folder)", service.list(USERNAME).filters().get(0).actions().get(0).folder());
  }

  /**
   * Another assistant is another filter: a change approved on the former one is refused.
   */
  @Test
  void theRevisionFollowsTheAssistant() {
    EmailFilter filter = filter(11, "Bills");
    FilterAction asked = new FilterAction(FilterAction.AGENT, null, null, "ONE", "Sum up", List.of("NOTE"), null, null, false);
    filter.setActions(List.of(asked));
    String before = EmailFilterRequestService.revision(filter);
    filter.setActions(List.of(new FilterAction(FilterAction.AGENT, null, null, "TWO", "Sum up", List.of("NOTE"), null, null, false)));
    assertNotEquals(before, EmailFilterRequestService.revision(filter));
  }

  /**
   * Why a filter was turned off is told in words, never as a code.
   *
   * @throws Exception never
   */
  @Test
  void whyAFilterWasTurnedOffIsToldInWords() throws Exception {
    EmailFilter unreadable = filter(11, "Bills");
    unreadable.setLastError(EmailFilterService.UNREADABLE);
    EmailFilter failed = filter(12, "News");
    failed.setLastError("emailConnector.other");
    when(emailFilterService.readFilters(USERNAME)).thenReturn(List.of(unreadable, failed));
    List<String> problems = service.list(USERNAME).filters().stream().map(MailFilterModel::problem).filter(Objects::nonNull).toList();
    assertEquals(2, problems.size());
    assertTrue(problems.get(0).startsWith("eXo can't read"), problems.get(0));
    assertTrue(problems.stream().noneMatch(problem -> problem.contains("emailConnector")), problems.toString());
  }

  /**
   * A failure tells the assistant nothing of its cause.
   *
   * @throws Exception never
   */
  @Test
  void aFailureTellsNothingOfItsCause() throws Exception {
    when(emailFilterService.readFilters(USERNAME)).thenThrow(new IllegalStateException("jdbc:secret"));
    assertEquals(EmailFilterRequestService.FAILED,
                 assertThrows(MailFilterRefusedException.class, () -> service.list(USERNAME)).getMessage());
    assertRefused(creation("Bills", from("acme"), List.of(Map.of("type", "STAR"))), EmailFilterRequestService.FAILED);
  }

  /**
   * @param name the folder as the assistant names it
   * @return the folder's name on the card
   */
  private String folderShownFor(String name) {
    MailFilterRequest request = MailFilterRequest.of(creation("A", from("acme"), List.of(Map.of("type", "MOVE_TO_FOLDER", "folder", name))));
    return service.card(MailFilterRequest.CREATE, USERNAME, request).filter().actions().get(0).folder();
  }

  /**
   * @param arguments a creation's arguments
   * @param words what the refusal says
   */
  private void assertRefused(Map<String, Object> arguments, String words) {
    assertRefused(MailFilterRequest.CREATE, MailFilterRequest.of(arguments), words);
  }

  /**
   * @param tool the tool
   * @param request the change
   * @param words what the refusal says
   */
  private void assertRefused(String tool, MailFilterRequest request, String words) {
    MailFilterRefusedException e = assertThrows(MailFilterRefusedException.class, () -> service.check(tool, USERNAME, request));
    assertTrue(e.getMessage().contains(words), e.getMessage());
  }

  /**
   * @param name the filter's name
   * @param conditions its conditions
   * @param actions its actions
   * @return a creation's arguments, as the assistant sends them
   */
  private static Map<String, Object> creation(String name, List<Map<String, Object>> conditions, List<Map<String, Object>> actions) {
    Map<String, Object> arguments = new HashMap<>();
    arguments.put("name", name);
    arguments.put("conditions", conditions);
    arguments.put("actions", actions);
    return arguments;
  }

  /**
   * @param text what the sender contains
   * @return the condition
   */
  private static List<Map<String, Object>> from(String text) {
    return List.of(Map.of("field", "FROM", "operator", "CONTAINS", "value", text));
  }

  /**
   * @param filterId the filter
   * @param revision its digest
   * @param name its name
   * @param enabled its new state, or null
   * @return the change
   */
  private static MailFilterRequest change(String filterId, String revision, String name, Boolean enabled) {
    Map<String, Object> arguments = new HashMap<>(Map.of("filter_id", filterId, "revision", revision, "name", name));
    arguments.put("enabled", enabled);
    return MailFilterRequest.of(arguments);
  }

  /**
   * @param id its id
   * @param name its name
   * @return a stored eXo filter, on
   */
  private static EmailFilter filter(long id, String name) {
    EmailFilter filter = new EmailFilter();
    filter.setId(id);
    filter.setKind(EmailFilter.KIND_EXO);
    filter.setName(name);
    filter.setEnabled(true);
    filter.setMatchAll(true);
    filter.setConditions(List.of(new ServerRule.Condition("FROM", "CONTAINS", null, "acme")));
    filter.setActions(List.of(action(FilterAction.STAR)));
    return filter;
  }

  /**
   * @param type its type
   * @return an action without parameters
   */
  private static FilterAction action(String type) {
    return new FilterAction(type, null, null, null, null, null, null);
  }

  /**
   * @param ref its reference
   * @param name its name
   * @return a rule of the mail server, on
   */
  private static ServerRule rule(String ref, String name) {
    return new ServerRule(ref,
                          name,
                          true,
                          true,
                          List.of(new ServerRule.Condition("FROM", "CONTAINS", null, "air")),
                          List.of(new ServerRule.Action(ServerRule.MARK_READ, null, null, null, null)),
                          false);
  }

  /**
   * @param id its id
   * @param displayName its name
   * @param remoteName its full name on the server
   * @param followed whether eXo follows it
   * @return a folder of the user's own mailbox
   */
  private static EmailFolder folder(long id, String displayName, String remoteName, boolean followed) {
    EmailFolder folder = new EmailFolder();
    folder.setId(id);
    folder.setDisplayName(displayName);
    folder.setRemoteName(remoteName);
    folder.setSyncEnabled(followed);
    return folder;
  }
}

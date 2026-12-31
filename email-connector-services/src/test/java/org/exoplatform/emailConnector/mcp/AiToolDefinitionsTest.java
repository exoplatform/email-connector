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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import org.exoplatform.emailConnector.service.EmailBoxService;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Guards the contract that makes a tool exist at all: every public method of
 * the MCP tool plugins must have a matching entry (its snake_case name) in
 * {@code ai-tool-definitions.json} — a tool missing from that file is silently
 * dropped at runtime, which no other test would ever notice — and the entries
 * must not name methods that are gone. Also pins the approval flags of the
 * tools whose writes must never run unconfirmed.
 */
class AiToolDefinitionsTest {

  /** The tool plugin classes whose public methods become MCP tools. */
  private static final List<Class<?>> TOOL_PLUGINS   =
                                                   List.of(EmailMcpTool.class, EmailContactMcpTool.class, EmailFilterMcpTool.class);

  /** The tools that must carry {@code require_approval: true}. */
  private static final Set<String>    APPROVAL_TOOLS =
                                                     Set.of("send_email",
                                                            "reply_email",
                                                            "reply_all",
                                                            "forward_email",
                                                            "archive_email",
                                                            "delete_email",
                                                            "mark_read",
                                                            "mark_unread",
                                                            "remove_email_category",
                                                            "create_contact",
                                                            "send_email_draft",
                                                            "delete_email_draft",
                                                            "schedule_email_draft",
                                                            "reschedule_email",
                                                            "cancel_scheduled_email",
                                                            "create_mail_filter",
                                                            "set_mail_filter_enabled",
                                                            "delete_mail_filter");

  /**
   * Every public tool method must be declared in the JSON, and every JSON entry
   * must still name a tool method — the two sets are the same set.
   */
  @Test
  void everyToolMethodIsDeclaredAndViceVersa() throws Exception {
    Set<String> methodNames = new TreeSet<>();
    for (Class<?> plugin : TOOL_PLUGINS) {
      Arrays.stream(plugin.getDeclaredMethods())
            .filter(method -> Modifier.isPublic(method.getModifiers()) && !method.isSynthetic())
            .map(Method::getName)
            .map(AiToolDefinitionsTest::toSnakeCase)
            .forEach(methodNames::add);
    }
    Set<String> declaredNames = new TreeSet<>(readDefinitions().keySet());
    assertEquals(declaredNames,
                 methodNames,
                 "Tool methods and ai-tool-definitions.json entries must match one to one: "
                     + "a method missing from the JSON is silently dropped at runtime, "
                     + "and a JSON entry without a method promises a tool that does not exist.");
  }

  /**
   * The write tools that reach the outside world or the user's data must be
   * approval-gated, and the read tools must not be — an approval prompt on
   * every search would train the user to click through the ones that matter.
   */
  @Test
  void approvalFlagsMatchTheToolsRiskiness() throws Exception {
    Map<String, JsonNode> definitions = readDefinitions();
    for (String name : APPROVAL_TOOLS) {
      JsonNode tool = definitions.get(name);
      assertTrue(tool != null && tool.path("require_approval").asBoolean(false),
                 "Tool " + name + " must carry require_approval: true");
    }
    // EXO-91674: preparing, changing and listing drafts never leaves the user's mailbox,
    // so a batch of prepared drafts does not ask once per draft. EXO-91996: listing the
    // scheduled mails is a read.
    for (String name : Set.of("search_contacts",
                              "get_contact",
                              "suggest_recipients",
                              "list_shared_mailboxes",
                              "create_email_draft",
                              "update_email_draft",
                              "list_email_drafts",
                              "list_scheduled_emails",
                              "list_mail_filters")) {
      JsonNode tool = definitions.get(name);
      assertFalse(tool == null || tool.path("require_approval").asBoolean(false),
                  "Read tool " + name + " must not be approval-gated");
    }
  }

  /**
   * EXO-98315 -- the tools that change a mail filter, and only they, always show their
   * card, which no administrator switches off; and the check before the card covers each.
   *
   * @throws Exception when the definitions cannot be read
   */
  @Test
  void theToolsThatChangeAMailFilterAlwaysAsk() throws Exception {
    Set<String> marked = new TreeSet<>();
    readDefinitions().forEach((name, tool) -> {
      if (tool.path("always_ask").asBoolean(false)) {
        marked.add(name);
      }
    });
    assertEquals(new TreeSet<>(EmailFilterWritePrecheck.TOOLS), marked);
  }

  /**
   * {@code add_email_category} is the one tool of the mail auto-categorizer,
   * which runs in the background as the mailbox owner: no chat shows its
   * approval card and no standing approval covers it, so a gated call would
   * wait out the approval timeout and apply no category.
   */
  @Test
  void addEmailCategoryStaysUngatedForTheBackgroundCategorizer() throws Exception {
    JsonNode tool = readDefinitions().get("add_email_category");
    assertTrue(tool != null && !tool.path("require_approval").asBoolean(true),
               "add_email_category must carry require_approval: false");
  }

  /**
   * EXO-90555 -- a tool that takes a {@code mailbox} declares it, and a tool that
   * declares one takes it: an undeclared parameter is never sent by an agent, so the
   * tool would silently act on the user's own mailbox; a declared one the method lacks
   * is dropped, with the same effect. And the one new tool is a read, flagged as such.
   */
  @Test
  void aMailboxParameterIsDeclaredWhereverAToolTakesIt() throws Exception {
    Map<String, JsonNode> definitions = readDefinitions();
    Set<String> taking = new TreeSet<>();
    for (Method method : EmailMcpTool.class.getDeclaredMethods()) {
      if (!Modifier.isPublic(method.getModifiers()) || method.isSynthetic()) {
        continue;
      }
      for (java.lang.reflect.Parameter parameter : method.getParameters()) {
        assertTrue(parameter.isNamePresent(), "compiled with -parameters, or tool arguments bind to null");
        if ("mailbox".equals(parameter.getName())) {
          taking.add(toSnakeCase(method.getName()));
        }
      }
    }
    Set<String> declaring = new TreeSet<>();
    definitions.forEach((name, tool) -> {
      if (tool.path("input_schema").path("properties").has("mailbox")) {
        declaring.add(name);
      }
    });
    assertEquals(declaring, taking);
    assertEquals(16, taking.size(), "every email tool but the account, the categories and the listing of shares");
    String search = definitions.get("search_emails").path("description").asText();
    assertTrue(search.contains("never a mail_remote_id in its place") && search.contains("With mailbox"),
               "the chaining rule and the mailbox sentence are the description the model reads");
    // A hit not in the synced copy cannot be opened by the reading tools, which read that
    // copy: no description may send the model to one with its mail_remote_id.
    assertTrue(search.contains("A hit without an email_id is not in the synced copy"), search);
    assertFalse(search.contains("use its mail_remote_id"), search);
    String thread = definitions.get("get_email_thread").path("description").asText();
    assertFalse(thread.contains("mail_remote_id) through get_email_full"), thread);
    JsonNode listing = definitions.get("list_shared_mailboxes");
    assertTrue(listing.path("annotations").path("readOnlyHint").asBoolean(false), "a read");
    assertFalse(listing.path("annotations").path("destructiveHint").asBoolean(true), "not destructive");
  }

  /** The tools that send a mail, and so take the name it leaves under (EXO-90585). */
  private static final Set<String>    SENDING_TOOLS  = Set.of("send_email", "reply_email", "reply_all", "forward_email");

  /**
   * EXO-90585 -- the four sending tools, and only they, take and declare an optional
   * {@code identity} limited to its three words; each stays approval-gated, and its
   * description tells the model to name, before approval, in whose name the mail
   * leaves, that the user's own is the default, and where the owner's allowed modes are
   * read. The listing of shares says it gives them.
   *
   * @throws Exception when the definitions cannot be read
   */
  @Test
  void anIdentityIsDeclaredOnTheFourSendingToolsAndTheApprovalMustNameIt() throws Exception {
    Map<String, JsonNode> definitions = readDefinitions();
    Set<String> taking = new TreeSet<>();
    for (Method method : EmailMcpTool.class.getDeclaredMethods()) {
      if (Modifier.isPublic(method.getModifiers()) && !method.isSynthetic()
          && Arrays.stream(method.getParameters()).anyMatch(parameter -> "identity".equals(parameter.getName()))) {
        taking.add(toSnakeCase(method.getName()));
      }
    }
    Set<String> declaring = new TreeSet<>();
    definitions.forEach((name, tool) -> {
      if (tool.path("input_schema").path("properties").has("identity")) {
        declaring.add(name);
      }
    });
    assertEquals(new TreeSet<>(SENDING_TOOLS), taking);
    assertEquals(new TreeSet<>(SENDING_TOOLS), declaring);
    for (String name : SENDING_TOOLS) {
      JsonNode tool = definitions.get(name);
      JsonNode identity = tool.path("input_schema").path("properties").path("identity");
      assertEquals("[\"me\",\"owner_on_behalf\",\"owner\"]", identity.path("enum").toString(), name);
      tool.path("input_schema").path("required").forEach(required -> assertFalse("identity".equals(required.asText()),
                                                                                 name + ": the user's own name is the default"));
      assertTrue(tool.path("require_approval").asBoolean(false), name);
      String description = tool.path("description").asText();
      assertTrue(description.contains("goes out in the user's own name unless identity names the owner"), name + ": " + description);
      assertTrue(description.contains("always say in words in whose name it leaves: 'as you', 'on behalf of <owner's name>' or 'as <owner's name>'"),
                 name + ": " + description);
      assertTrue(description.contains("send_modes"), name + ": " + description);
      assertFalse(description.contains(".."), name + ": a sentence ends once");
      assertFalse(description.contains("on behalf of the current user"),
                  name + ": \"on behalf of\" names the owner_on_behalf identity only");
      assertFalse(description.contains("from the user's own address, with a copy"), name + ": " + description);
      assertFalse(description.contains("still goes out from the user's own address"), name + ": " + description);
    }
    assertTrue(definitions.get("reply_all").path("description").asText().contains("The owner is not copied, whatever the identity."));
    assertTrue(definitions.get("list_shared_mailboxes").path("description").asText().contains("send_modes"));
  }

  /**
   * EXO-90585 -- the approval card of each sending tool shows the identity argument as
   * given, and says what an empty one and each of the three words mean: the card is
   * drawn from the arguments before the tool runs, so it is where the user sees in whose
   * name the mail leaves. The bundle ships in the webapp module, next door. The
   * English text is Crowdin's source, which the POs reword, so the test checks what the
   * card must carry rather than its sentence.
   *
   * @throws Exception when the bundle cannot be read
   */
  @Test
  void theApprovalCardOfEachSendingToolShowsTheIdentity() throws Exception {
    // Surefire runs in the module's basedir and says so; an IDE run from the repository
    // root does not, so the path starts from basedir whenever it is given.
    java.nio.file.Path bundle = java.nio.file.Path.of(System.getProperty("basedir", "."),
                                                      "..",
                                                      "email-connector-webapps",
                                                      "src",
                                                      "main",
                                                      "resources",
                                                      "locale",
                                                      "portlet",
                                                      "AiAgentChat_en.properties");
    assertTrue(java.nio.file.Files.isRegularFile(bundle), bundle.toAbsolutePath().toString());
    java.util.Properties texts = new java.util.Properties();
    try (java.io.Reader reader = java.nio.file.Files.newBufferedReader(bundle, java.nio.charset.StandardCharsets.UTF_8)) {
      texts.load(reader);
    }
    for (String name : SENDING_TOOLS) {
      String text = texts.getProperty("AiAgentChat.tool.confirm." + name);
      assertTrue(text != null && text.contains("<strong>{identity}</strong>"), name + ": " + text);
      assertTrue(text.contains("<strong>{mailbox}</strong>"), name + ": " + text);
      // what an empty identity and each of the three words mean
      for (String meaning : java.util.List.of("empty", "me:", "owner_on_behalf:", "owner:")) {
        assertTrue(text.contains(meaning), name + " must explain '" + meaning + "': " + text);
      }
    }
  }

  /**
   * EXO-90592 -- the reply tools declare, and require, the recipients the approval card
   * shows: every argument the method takes is declared (an undeclared one is never
   * sent, and the reply would be refused), and to -- with cc for reply_all -- is
   * required, so the card never goes out without them. The reading tools say where the
   * model reads them from.
   */
  @Test
  void theReplyToolsRequireTheRecipientsTheApprovalShows() throws Exception {
    Map<String, JsonNode> definitions = readDefinitions();
    Map<String, List<String>> requiredRecipients = Map.of("reply_email", List.of("to"), "reply_all", List.of("to", "cc"));
    for (Method method : EmailMcpTool.class.getDeclaredMethods()) {
      String name = toSnakeCase(method.getName());
      if (!Modifier.isPublic(method.getModifiers()) || !requiredRecipients.containsKey(name)) {
        continue;
      }
      JsonNode schema = definitions.get(name).path("input_schema");
      Set<String> declared = new TreeSet<>();
      schema.path("properties").fieldNames().forEachRemaining(declared::add);
      Set<String> taken = new TreeSet<>();
      for (java.lang.reflect.Parameter parameter : method.getParameters()) {
        taken.add(toSnakeCase(parameter.getName()));
      }
      assertEquals(declared, taken, name + " declares exactly what it takes");
      Set<String> required = new TreeSet<>();
      schema.path("required").forEach(field -> required.add(field.asText()));
      for (String recipients : requiredRecipients.get(name)) {
        assertTrue(required.contains(recipients), name + " requires " + recipients);
        assertEquals("array", schema.path("properties").path(recipients).path("type").asText(), name + "." + recipients);
      }
      assertTrue(definitions.get(name).path("description").asText().contains("refused and nothing is sent"), name);
    }
    assertTrue(definitions.get("get_email_thread").path("description").asText().contains("(to) and copied to (cc)"));
    assertTrue(definitions.get("get_email_by_id").path("description").asText().contains("its to and cc recipients"));
  }

  /**
   * The draft tools' schemas bound {@code document_ids} by the very number the mailbox
   * service refuses a call over (EXO-91676), so a change of the service limit cannot
   * leave a schema promising another.
   *
   * @throws Exception when the definitions cannot be read
   */
  @Test
  void theDraftToolsBoundTheirDocumentsByTheServiceLimit() throws Exception {
    Map<String, JsonNode> definitions = readDefinitions();
    for (String tool : List.of("create_email_draft", "update_email_draft")) {
      JsonNode documentIds = definitions.get(tool).path("input_schema").path("properties").path("document_ids");
      assertEquals(EmailBoxService.MAX_DOCUMENTS_PER_CALL, documentIds.path("maxItems").asInt(-1), tool);
    }
  }

  /**
   * create_email_draft states the size a mail may carry as the mailbox service caps it,
   * so a change of the cap cannot leave the description promising another.
   *
   * @throws Exception when the definitions cannot be read
   */
  @Test
  void theDraftDescriptionStatesTheServiceAttachmentCap() throws Exception {
    String description = readDefinitions().get("create_email_draft").path("description").asText();
    assertTrue(description.contains(EmailBoxService.MAX_OUTGOING_ATTACHMENTS_MB + " MB"), description);
  }

  /**
   * The user may correct the subject and the message of a new e-mail on the
   * approval card, never who receives it (EXO-98632).
   *
   * @throws Exception never
   */
  @Test
  void onlyTheSubjectAndTheMessageCanBeEditedOnTheCard() throws Exception {
    Map<String, String> texts = new HashMap<>();
    readDefinitions().forEach((name, tool) -> {
      if (tool.has("text_arguments")) {
        texts.put(name, tool.get("text_arguments").toString());
      }
    });
    assertEquals(Map.of("send_email", "{\"subject\":\"line\",\"body_html\":\"html\"}"), texts);
  }

  /**
   * Reads the shipped tool definitions off the classpath, keyed by tool name.
   *
   * @return the name → definition map
   * @throws Exception when the resource is missing or unparsable
   */
  private Map<String, JsonNode> readDefinitions() throws Exception {
    // Duplicate keys refused (EXO-90555 review): the MCP server's plain ObjectMapper keeps
    // the LAST of two "description" keys silently, so a sentence added to the first never
    // reaches the model -- search_emails carried two for months.
    JsonNode root = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                                      .readTree(getClass().getResourceAsStream("/ai-tool-definitions.json"));
    Map<String, JsonNode> byName = new HashMap<>();
    root.path("tools").forEach(tool -> byName.put(tool.path("name").asText(), tool));
    return byName;
  }

  /**
   * The camelCase → snake_case conversion the MCP server applies to derive a
   * tool name from a method name.
   *
   * @param methodName the Java method name
   * @return the tool name
   */
  private static String toSnakeCase(String methodName) {
    return methodName.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase();
  }
}

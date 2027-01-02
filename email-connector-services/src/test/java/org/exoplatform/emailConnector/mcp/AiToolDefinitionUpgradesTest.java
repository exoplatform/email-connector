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

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * An instance that booted once keeps the tool definitions it stored, and takes
 * a changed one only when {@code ai-tool-definition-upgrades.json} lists the
 * digest of what it stored (mcp-server's {@code McpServerToolService}). The
 * digest is the SHA-256 of the definition's description and input schema,
 * keys sorted at every level, as mcp-server computes it.
 */
class AiToolDefinitionUpgradesTest {

  private static final JsonMapper          MAPPER                    = JsonMapper.builder().build();

  /** How many earlier definitions of each changed tool the history of every ref holds. */
  private static final Map<String, Integer> EARLIER_DEFINITIONS       = Map.of("list_emails", 10, "get_unread_count", 2, "search_emails", 22,
                                                                               "create_mail_filter", 2, "delete_email", 4);

  /**
   * The definition of list_emails feature/rtd shipped before its page was
   * capped and counted (EXO-94363), the one its instances stored.
   */
  private static final String               LIST_EMAILS_BEFORE_94363 =
                                                                     "e9ff224c2207d720aa2e354f784a2754d759c284dc8d9d61963b894452f6c8a8";

  /**
   * The definition of list_emails feature/rtd shipped once its page was capped
   * and counted (EXO-94363), before it sent a count over a period to
   * search_emails (EXO-95694).
   */
  private static final String               LIST_EMAILS_BEFORE_95694 =
                                                                     "7e4d0cdd6b2a468ac82869c91c5e7cf9bb157df09f040abdbc1146dc0a7bea8c";

  /**
   * The definition of get_unread_count every ref shipped before it named the
   * mirror's limit and sent an unread question to search_emails (EXO-95694).
   */
  private static final String               UNREAD_COUNT_BEFORE_95694 =
                                                                      "055819ce05e03837bfb2faee74d9b59f06e58b3e985d4891b17c470dba2f7524";

  /**
   * The definition of search_emails feature/rtd shipped before it said what a
   * search with no criterion returns (EXO-98432), the one its instances stored.
   */
  private static final String               SEARCH_EMAILS_BEFORE_98432 =
                                                                       "55e4f0c589f08654540e1fbd271d8bb70634396b913781e81f1f13bc5fbf04e5";

  /**
   * The definition of create_mail_filter feature/rtd shipped before it said the
   * assistant proposes actions the user decides on (EXO-98504), the one its
   * instances stored.
   */
  private static final String               MAIL_FILTER_BEFORE_98504 =
                                                                     "832eba8c84548e7d87c0a5a197cd154b004e80fabc405e672b486e05ea0e1179";

  /**
   * The definition of delete_email feature/rtd shipped before it said where the
   * emails go (EXO-98516).
   */
  private static final String               DELETE_EMAIL_BEFORE_98516 =
                                                                     "9c483f4c21bbfb1ee21f49d0afb3b7e998411d0d518b27cbfc4f05fbd4f81d42";

  /**
   * Each changed tool lists every earlier definition, the one feature/rtd
   * shipped included, and never the one it ships, which an instance keeps
   * anyway. Mutants: a digest removed, the shipped digest added, the entry
   * dropped.
   *
   * @throws Exception never
   */
  @Test
  void eachChangedToolListsItsEarlierDefinitionsOnly() throws Exception {
    Map<String, List<String>> replaced = replacedDefinitions();
    Map<String, String> shipped = shippedDigests();

    assertEquals(EARLIER_DEFINITIONS.keySet(), replaced.keySet());
    EARLIER_DEFINITIONS.forEach((name, count) -> {
      List<String> digests = replaced.get(name);
      assertEquals(count.intValue(), digests.size(), name);
      assertEquals(count.intValue(), Set.copyOf(digests).size(), name);
      assertFalse(digests.contains(shipped.get(name)), name + " lists its shipped definition");
      digests.forEach(digest -> assertTrue(digest.matches("[0-9a-f]{64}"), digest));
    });
    assertTrue(replaced.get("list_emails").contains(LIST_EMAILS_BEFORE_94363));
    assertTrue(replaced.get("list_emails").contains(LIST_EMAILS_BEFORE_95694));
    assertTrue(replaced.get("get_unread_count").contains(UNREAD_COUNT_BEFORE_95694));
    assertTrue(replaced.get("search_emails").contains(SEARCH_EMAILS_BEFORE_98432));
    assertTrue(replaced.get("create_mail_filter").contains(MAIL_FILTER_BEFORE_98504));
    assertTrue(replaced.get("delete_email").contains(DELETE_EMAIL_BEFORE_98516));
  }

  /**
   * search_emails asks for a criterion, sends a request for the latest emails to
   * list_emails, and says that without a criterion its emails match nothing
   * (EXO-98432). Mutant: any of the three dropped.
   *
   * @throws Exception never
   */
  @Test
  void theSearchDefinitionSendsTheLatestEmailsToTheList() throws Exception {
    String search = definitions().get("search_emails").path("description").asString();
    assertTrue(search.contains("Give at least one criterion; all given criteria must match."), search);
    assertTrue(search.contains("For the user's latest emails with nothing to search for, use list_emails"), search);
    assertTrue(search.contains("returns the folder's newest emails, which match nothing, with total_matches counting the whole folder and a 'notice' saying so"), search);
  }

  /**
   * get_unread_count says its figure is the mirror's, which can show 0 while
   * the mail server holds unread emails, and in the user's own mailbox sends
   * the question whether the user has unread emails to search_emails, which
   * reads a shared mailbox's mirror, never its server; list_emails sends a
   * count over a period in the user's own mailbox to search_emails, which
   * returns no bodies (EXO-95694). Mutants: either sentence dropped, or its
   * own-mailbox scope dropped.
   *
   * @throws Exception never
   */
  @Test
  void theCountToolsSendACountToTheServerSearch() throws Exception {
    String unread = definitions().get("get_unread_count").path("description").asString();
    assertTrue(unread.contains("it can show 0 unread while the mail server holds many"), unread);
    assertTrue(unread.contains("in the user's own mailbox, to tell the user whether they have unread emails, or how many, "
        + "use search_emails with unread = true, whose total_matches is the mail server's count"), unread);
    assertTrue(unread.contains("give this tool's figure only as the mirror's"), unread);
    assertTrue(unread.contains("the same copy search_emails reads for that mailbox, never its mail server"), unread);
    String list = definitions().get("list_emails").path("description").asString();
    assertTrue(list.contains("In the user's own mailbox, to count emails, or to say who sent them, over a day or a period, "
        + "use search_emails with since_date"), list);
    assertTrue(list.contains("it counts on the mail server and returns no bodies"), list);
  }

  /**
   * The list_emails definition states the page cap and the body cut the tool
   * applies (EXO-94363), where a whole body is read, and that count is what
   * the mirror holds, a folder's latest emails only, never the folder's
   * total. Mutant: the cap changed in the code only.
   *
   * @throws Exception never
   */
  @Test
  void theListDefinitionStatesTheCapAndTheCutTheToolApplies() throws Exception {
    String description = definitions().get("list_emails").path("description").asString();
    assertTrue(description.contains("at most " + EmailMcpTool.MAX_LIST_LIMIT), description);
    assertTrue(description.contains("cut at 1500 characters"), description);
    assertTrue(description.contains("count") && description.contains("has_more"), description);
    assertTrue(description.contains("get_email_by_id reads one email whole"), description);
    assertTrue(description.contains("how many emails of that folder the mirror holds"), description);
    assertTrue(description.contains("the mirror holds each folder's latest emails only"), description);
    assertTrue(description.contains("a folder may hold more than count"), description);
  }

  /**
   * The digest reads the definition, not its layout: the keys of the input
   * schema in another order give the same digest.
   *
   * @throws Exception never
   */
  @Test
  void theDigestIsTheStoredDefinitionsOne() throws Exception {
    JsonNode schema = MAPPER.readTree("{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"integer\"}}}");
    JsonNode reordered = MAPPER.readTree("{\"properties\":{\"a\":{\"type\":\"integer\"}},\"type\":\"object\"}");
    assertEquals(digest("d", schema), digest("d", reordered));
    assertFalse(digest("d", schema).equals(digest("d.", schema)));
  }

  /**
   * @return by tool name, the digests the upgrades file lists
   * @throws Exception when it can't be read
   */
  private static Map<String, List<String>> replacedDefinitions() throws Exception {
    Map<String, List<String>> replaced = new HashMap<>();
    read("ai-tool-definition-upgrades.json").path("tools").forEach(tool -> {
      List<String> digests = new ArrayList<>();
      tool.path("replaced_definitions").forEach(digest -> digests.add(digest.asString()));
      replaced.put(tool.path("name").asString(), digests);
    });
    return replaced;
  }

  /**
   * @return by tool name, the digest of the definition the add-on ships
   * @throws Exception when it can't be read
   */
  private static Map<String, String> shippedDigests() throws Exception {
    Map<String, String> digests = new HashMap<>();
    for (Map.Entry<String, JsonNode> tool : definitions().entrySet()) {
      digests.put(tool.getKey(), digest(tool.getValue().path("description").asString(), tool.getValue().path("input_schema")));
    }
    return digests;
  }

  /**
   * @return by tool name, the definitions the add-on ships
   * @throws Exception when they can't be read
   */
  private static Map<String, JsonNode> definitions() throws Exception {
    Map<String, JsonNode> byName = new HashMap<>();
    read("ai-tool-definitions.json").path("tools").forEach(tool -> byName.put(tool.path("name").asString(), tool));
    return byName;
  }

  /**
   * @param resource a resource of the add-on's classpath
   * @return its JSON tree
   * @throws Exception when it can't be read
   */
  private static JsonNode read(String resource) throws Exception {
    try (InputStream input = EmailMcpTool.class.getClassLoader().getResourceAsStream(resource)) {
      return MAPPER.readTree(input);
    }
  }

  /**
   * @param description a tool's description
   * @param inputSchema its input schema
   * @return the definition's digest, as mcp-server computes it
   * @throws Exception never
   */
  private static String digest(String description, JsonNode inputSchema) throws Exception {
    ObjectNode definition = MAPPER.createObjectNode();
    definition.put("description", description);
    definition.set("input_schema", inputSchema);
    byte[] hash = MessageDigest.getInstance("SHA-256")
                               .digest(MAPPER.writeValueAsString(withSortedKeys(definition)).getBytes(StandardCharsets.UTF_8));
    return HexFormat.of().formatHex(hash);
  }

  /**
   * @param node a JSON tree
   * @return a copy whose objects list their keys in sorted order at every
   *         level
   */
  private static JsonNode withSortedKeys(JsonNode node) {
    if (node.isObject()) {
      ObjectNode sorted = MAPPER.createObjectNode();
      List<Map.Entry<String, JsonNode>> properties = new ArrayList<>(node.properties());
      properties.sort(Map.Entry.comparingByKey());
      properties.forEach(property -> sorted.set(property.getKey(), withSortedKeys(property.getValue())));
      return sorted;
    } else if (node.isArray()) {
      ArrayNode array = MAPPER.createArrayNode();
      node.values().forEach(value -> array.add(withSortedKeys(value)));
      return array;
    } else {
      return node;
    }
  }
}

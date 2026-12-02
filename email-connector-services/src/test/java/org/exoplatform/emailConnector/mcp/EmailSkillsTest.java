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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The skills the email add-on ships, checked against the rules the assistant
 * applies when it loads them, so that a broken skill fails the build instead
 * of being skipped at start with a WARN, and against the rules email-counts
 * carries (EXO-95694): unread and per-period counts come from search_emails on
 * the mail server, from each email's envelope, and the synced copy's count is
 * named as the copy's.
 */
class EmailSkillsTest {

  private static final JsonMapper   MAPPER              = JsonMapper.builder().build();

  /** The skills the index lists, in its order. */
  private static final List<String> SKILLS              = List.of("email-counts");

  /** The label the assistant's administration shows for the add-on. */
  private static final String       ADDON               = "Email";

  /** The Work Areas category the skills are filed under. */
  private static final String       CATEGORY            = "workAreaCommunicationAndCalendarCategory";

  /** The longest description the assistant accepts. */
  private static final int          MAX_DESCRIPTION     = 1024;

  /** The longest skill text the assistant applies (meeds.ai.skills.maxSkillLength). */
  private static final int          MAX_SKILL_LENGTH    = 12000;

  /**
   * The tools the email-counts body names only to say a count never calls
   * them: they carry each email's text.
   */
  private static final Set<String>  NAMED_NOT_CALLED    = Set.of("list_emails",
                                                                 "get_email_full",
                                                                 "get_email_by_id",
                                                                 "get_email_thread");

  /**
   * The SHA-256 of the email-counts body: any change to its wording, beyond
   * the rules {@link #emailCountsCountsOnTheMailServer()} names, fails this
   * test until the digest is updated with it, so no sentence changes unseen.
   */
  private static final String       EMAIL_COUNTS_BODY   = "3915cde522380f0c2b3c2c216707abf360394a72570e42f6b5bc25714124b157";

  /**
   * The English chat bundle, in the webapps module, where the assistant reads
   * a shipped skill's title in the reader's language (EXO-95865) and Crowdin
   * translates it.
   */
  private static final Path         CHAT_BUNDLE         = Path.of("..",
                                                                  "email-connector-webapps",
                                                                  "src",
                                                                  "main",
                                                                  "resources",
                                                                  "locale",
                                                                  "portlet",
                                                                  "AiAgentChat_en.properties");

  /** The key of a shipped skill's title in the chat bundle, as the assistant reads it. */
  private static final String       SKILL_TITLE_KEY     = "AiAgentChat.skill.%s.title";

  /** The frontmatter keys the assistant reads, outside metadata. */
  private static final Set<String>  TOP_LEVEL_KEYS      = Set.of("name", "description", "allowed-tools", "metadata");

  /**
   * The index lists every shipped skill and names the add-on. Mutant: the
   * skill removed from the index, or the add-on label changed.
   *
   * @throws Exception never
   */
  @Test
  void theIndexListsEverySkill() throws Exception {
    JsonNode index = MAPPER.readTree(resource("ai-skills.json"));
    assertEquals(ADDON, index.path("addon").asString());
    List<String> listed = new ArrayList<>();
    index.path("skills").forEach(name -> listed.add(name.asString()));
    assertEquals(SKILLS, listed);
  }

  /**
   * Every skill the index lists has its title in the English chat bundle
   * (EXO-95865), where Crowdin translates it, and that title is the skill
   * file's own exo-title, so an English reader reads the same title through
   * either. Mutants: a key removed; a title changed in one place only.
   *
   * @throws Exception never
   */
  @Test
  void everySkillHasItsTitleInTheEnglishBundle() throws Exception {
    Properties bundle = new Properties();
    try (Reader reader = Files.newBufferedReader(CHAT_BUNDLE, StandardCharsets.UTF_8)) {
      bundle.load(reader);
    }
    JsonNode skills = MAPPER.readTree(resource("ai-skills.json")).path("skills");
    assertFalse(skills.isEmpty());
    for (JsonNode node : skills) {
      String name = node.asString();
      Object metadata = frontmatter(skill(name)).get("metadata");
      assertTrue(metadata instanceof Map, name + " metadata is not a mapping");
      Object title = ((Map<?, ?>) metadata).get("exo-title");
      assertTrue(title instanceof String, name + " has no exo-title");
      assertEquals(title, bundle.getProperty(SKILL_TITLE_KEY.formatted(name)), name + " has another title in the English bundle");
    }
  }

  /**
   * Each skill is valid for the assistant: its frontmatter is YAML whose
   * top-level keys are name, description, allowed-tools and metadata, and
   * whose metadata is a mapping of strings only (an unquoted number or a key
   * moved out of metadata is refused or dropped at start), its name is its folder's, its
   * description is set and short enough, its text fits the length the
   * assistant applies, it applies to EVA alone (a second agent would leave it
   * out of EVA's turns whenever that agent's specialist is not preselected),
   * it is filed under the communication work area, its optional tools are
   * among its allowed ones, every allowed tool is a read-only email tool, and
   * every email tool its body names is allowed or named as never called for a
   * count. Mutants: the name changed, a second agent added, an optional tool
   * not allowed, a write tool allowed, a tool named in the body left out,
   * exo-version unquoted, exo-agents moved out of metadata, a stray quote
   * breaking the YAML.
   *
   * @throws Exception never
   */
  @Test
  void everySkillIsValidForTheAssistant() throws Exception {
    Map<String, JsonNode> tools = new HashMap<>();
    MAPPER.readTree(resource("ai-tool-definitions.json"))
          .path("tools")
          .forEach(tool -> tools.put(tool.path("name").asString(), tool));
    for (String name : SKILLS) {
      String text = skill(name);
      Map<String, Object> yaml = frontmatter(text);
      assertEquals(TOP_LEVEL_KEYS, yaml.keySet(), name);
      assertTrue(yaml.get("metadata") instanceof Map, name + " metadata is not a mapping");
      Map<String, String> frontmatter = new HashMap<>();
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) yaml.get("metadata")).entrySet()) {
        assertTrue(entry.getValue() instanceof String, name + " metadata." + entry.getKey() + " is not a string");
        frontmatter.put(String.valueOf(entry.getKey()), (String) entry.getValue());
      }
      for (String key : List.of("name", "description", "allowed-tools")) {
        assertTrue(yaml.get(key) instanceof String, name + " " + key + " is not a string");
        frontmatter.put(key, (String) yaml.get(key));
      }
      String body = body(text);
      assertEquals(name, frontmatter.get("name"));
      String description = frontmatter.get("description");
      assertNotNull(description, name);
      assertTrue(!description.isBlank() && description.length() <= MAX_DESCRIPTION, name);
      assertTrue(text.length() <= MAX_SKILL_LENGTH, name + " " + text.length());
      assertEquals(Set.of("COMPLETION"), words(frontmatter.get("exo-agents")), name);
      assertEquals(CATEGORY, frontmatter.get("exo-category"), name);
      Set<String> allowed = words(frontmatter.get("allowed-tools"));
      assertTrue(allowed.containsAll(words(frontmatter.get("exo-optional-tools"))), name + " " + allowed);
      for (String tool : allowed) {
        assertTrue(tools.containsKey(tool), name + " allows " + tool + ", no email tool");
        assertTrue(tools.get(tool).path("annotations").path("readOnlyHint").asBoolean(false),
                   name + " allows " + tool + ", which writes");
        assertFalse(tools.get(tool).path("require_approval").asBoolean(false), name + " allows " + tool);
      }
      for (String tool : tools.keySet()) {
        if (Pattern.compile("\\b" + tool + "\\b").matcher(body).find()) {
          assertTrue(allowed.contains(tool) || NAMED_NOT_CALLED.contains(tool),
                     name + " names " + tool + " outside allowed-tools");
        }
      }
    }
  }

  /**
   * email-counts counts unread emails with search_emails unread = true and its
   * total_matches, a period with since_date taken from the DATES block's line
   * for that period, last week bounded by its two dates, never
   * reads a body for a count, needs no sync, gives get_unread_count's figure
   * only as the synced copy's, writes nothing, names a shared mailbox's count
   * as its copy's, and leaves chat and notification questions to their own
   * tools. Mutant: any of the sentences these asserts name dropped or
   * reworded; the body's other wording is pinned by
   * {@link #emailCountsBodyIsTheReviewedOne()}.
   *
   * @throws Exception never
   */
  @Test
  void emailCountsCountsOnTheMailServer() throws Exception {
    String body = body(skill("email-counts"));
    assertTrue(body.contains("search_emails with unread = true and limit 10"), body);
    assertTrue(body.contains("Its total_matches is how many unread emails the server holds"), body);
    assertTrue(body.contains("Call it only when search_emails fails, and then give its figure as the synced copy's"), body);
    assertTrue(body.contains("search_emails with since_date, and until_date for a period that has ended, limit 50"), body);
    assertTrue(body.contains("Take the dates from the DATES block of your prompt, never work one out yourself"), body);
    assertTrue(body.contains("\"this week\" starts on the first date of its This week line"), body);
    assertTrue(body.contains("\"last week\" is since_date and until_date set to the two dates of its Last week line"), body);
    assertTrue(body.contains("When total_matches is larger than the hits, say the senders cover the newest ones only"), body);
    assertTrue(body.contains("For a count, never list_emails, get_email_full, get_email_by_id or get_email_thread"), body);
    assertTrue(body.contains("no refresh or sync is needed first"), body);
    assertTrue(body.contains("never mark an email read or unread, archive, move, delete, send, reply or forward"), body);
    assertTrue(body.contains("search_emails reads the user's synced copy of it, not its server"), body);
    assertTrue(body.contains("Unread chat messages, unread notifications or what happened in spaces are not email"), body);
    assertFalse(body.contains("sync_now"), "the body names no sync tool");
  }

  /**
   * The email-counts body's wording is the one its digest names, so a
   * sentence changed beyond the rules pinned above fails until the digest
   * moves with it. Mutant: any character of the body changed.
   *
   * @throws Exception never
   */
  @Test
  void emailCountsBodyIsTheReviewedOne() throws Exception {
    byte[] hash = MessageDigest.getInstance("SHA-256").digest(body(skill("email-counts")).getBytes(StandardCharsets.UTF_8));
    assertEquals(EMAIL_COUNTS_BODY, HexFormat.of().formatHex(hash));
  }

  /**
   * @param name a skill's name
   * @return its SKILL.md text
   * @throws Exception when it can't be read
   */
  private static String skill(String name) throws Exception {
    try (InputStream input = resource("skills/" + name + "/SKILL.md")) {
      assertNotNull(input, name + " is not shipped");
      return new String(input.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  /**
   * @param text a SKILL.md text
   * @return its frontmatter, read as YAML at least as strictly as the
   *         assistant reads it: an unquoted number, a key outside metadata
   *         or a broken quote fails here as it does at start, and an unquoted
   *         yes, no, on or off, which the assistant takes as a string, fails
   *         here too
   */
  @SuppressWarnings("unchecked")
  private static Map<String, Object> frontmatter(String text) {
    Object yaml = new Yaml(new SafeConstructor(new LoaderOptions())).load(text.split("---", 3)[1]);
    assertTrue(yaml instanceof Map, "the frontmatter is not a YAML mapping");
    return (Map<String, Object>) yaml;
  }

  /**
   * @param text a SKILL.md text
   * @return what follows its frontmatter
   */
  private static String body(String text) {
    return text.split("---", 3)[2];
  }

  /**
   * @param value a space-separated list, possibly null
   * @return its words
   */
  private static Set<String> words(String value) {
    return value == null || value.isBlank() ? Set.of() : new HashSet<>(Arrays.asList(value.trim().split("\\s+")));
  }

  /**
   * @param path a resource of the add-on's classpath
   * @return its stream, or null when it is not shipped
   */
  private static InputStream resource(String path) {
    return EmailMcpTool.class.getClassLoader().getResourceAsStream(path);
  }
}

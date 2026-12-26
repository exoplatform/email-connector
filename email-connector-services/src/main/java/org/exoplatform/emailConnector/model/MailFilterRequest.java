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
package org.exoplatform.emailConnector.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.emailConnector.exception.MailFilterRefusedException;

import io.meeds.mcp.server.util.McpToolUtils;

/**
 * A change of the user's mail filters as an assistant asked for it (EXO-98315): read the
 * same way for the check before the approval card, for the card and for the change once
 * approved.
 *
 * @param filterId the filter to change; null for a creation
 * @param revision the filter's digest as it was read; null for a creation
 * @param name the filter's name
 * @param matchAll true when every condition must hold
 * @param conditions the conditions, never null
 * @param actions the actions, never null
 * @param assistantInstruction what the filter's assistant is asked; null without one
 * @param assistantOutputs what the assistant's answer may do, never null
 * @param assistantSuggestsActions whether the assistant may suggest actions
 * @param stopProcessing whether the filters after it are skipped
 * @param enabled whether the filter runs once changed; null when not said
 * @param mailServerAgreement whether approving agrees that eXo manages the user's filters
 *          on their mail server
 */
public record MailFilterRequest(String filterId,
                                String revision,
                                String name,
                                boolean matchAll,
                                List<MailFilterConditionModel> conditions,
                                List<MailFilterActionModel> actions,
                                String assistantInstruction,
                                List<String> assistantOutputs,
                                boolean assistantSuggestsActions,
                                boolean stopProcessing,
                                Boolean enabled,
                                boolean mailServerAgreement) {

  /** The largest whole number a page reads without rounding it. */
  private static final long MAX_NUMBER = (1L << 53) - 1;

  /** The tool that creates a filter. */
  public static final String CREATE      = "create_mail_filter";

  /** The tool that turns a filter on or off. */
  public static final String SET_ENABLED = "set_mail_filter_enabled";

  /** The tool that deletes a filter. */
  public static final String DELETE      = "delete_mail_filter";

  /**
   * Strips the texts, a blank one being absent, and reads an absent list as empty.
   *
   * @param filterId as declared
   * @param revision as declared
   * @param name as declared
   * @param matchAll as declared
   * @param conditions as declared
   * @param actions as declared
   * @param assistantInstruction as declared
   * @param assistantOutputs as declared
   * @param assistantSuggestsActions as declared
   * @param stopProcessing as declared
   * @param enabled as declared
   * @param mailServerAgreement as declared
   */
  public MailFilterRequest {
    filterId = StringUtils.stripToNull(filterId);
    revision = StringUtils.stripToNull(revision);
    name = StringUtils.stripToNull(name);
    conditions = conditions == null ? List.of() : conditions;
    actions = actions == null ? List.of() : actions;
    assistantInstruction = StringUtils.stripToNull(assistantInstruction);
    assistantOutputs = assistantOutputs == null ? List.of() : assistantOutputs.stream().map(StringUtils::stripToNull).toList();
  }

  /**
   * Reads a tool call's arguments as the tool's method receives them: each name folded as
   * the MCP server folds it. The card, which gets the names as sent, is refused when two of
   * them name one argument, since the call keeps the first one only; the call, which gets
   * them folded, never sees the second. Refused on both sides is a value of another type than expected,
   * which the call may convert to one the card would not show.
   *
   * @param arguments the arguments, or null
   * @return the request
   * @throws MailFilterRefusedException when an argument is given twice, or is of another type
   *           than expected
   */
  public static MailFilterRequest of(Map<String, Object> arguments) {
    Map<String, Object> values = new HashMap<>();
    if (arguments != null) {
      arguments.forEach((sent, value) -> {
        String name = McpToolUtils.toCamelCase(sent);
        if (values.containsKey(name)) {
          throw new MailFilterRefusedException("The argument " + sent + " is given twice: send each argument once.");
        }
        values.put(name, value);
      });
    }
    List<MailFilterConditionModel> conditions = new ArrayList<>();
    for (Map<?, ?> entry : entries(values, "conditions")) {
      conditions.add(new MailFilterConditionModel(text(entry.get("field")),
                                                  text(entry.get("operator")),
                                                  text(entry.get("value")),
                                                  text(entry.get("header"))));
    }
    List<MailFilterActionModel> actions = new ArrayList<>();
    for (Map<?, ?> entry : entries(values, "actions")) {
      actions.add(new MailFilterActionModel(text(entry.get("type")),
                                            text(entry.get("folder")),
                                            text(entry.get("category")),
                                            text(entry.get("address"))));
    }
    List<String> outputs = new ArrayList<>();
    list(values, "assistantOutputs").forEach(output -> outputs.add(text(output)));
    return new MailFilterRequest(text(values.get("filterId")),
                                 text(values.get("revision")),
                                 text(values.get("name")),
                                 !Boolean.FALSE.equals(flag(values, "matchAll")),
                                 conditions,
                                 actions,
                                 text(values.get("assistantInstruction")),
                                 outputs,
                                 Boolean.TRUE.equals(flag(values, "assistantSuggestsActions")),
                                 Boolean.TRUE.equals(flag(values, "stopProcessing")),
                                 flag(values, "enabled"),
                                 Boolean.TRUE.equals(flag(values, "mailServerAgreement")));
  }

  /**
   * @param values the arguments
   * @param name a list argument's name
   * @return its entries, none when absent
   * @throws MailFilterRefusedException when it is not a list
   */
  private static List<?> list(Map<String, Object> values, String name) {
    Object value = values.get(name);
    if (value != null && !(value instanceof List<?>)) {
      throw new MailFilterRefusedException(McpToolUtils.toSnakeCase(name) + " is not a list.");
    }
    return value == null ? List.of() : (List<?>) value;
  }

  /**
   * @param values the arguments
   * @param name a list argument's name
   * @return its entries as maps
   * @throws MailFilterRefusedException when it is not a list of objects
   */
  private static List<Map<?, ?>> entries(Map<String, Object> values, String name) {
    List<Map<?, ?>> entries = new ArrayList<>();
    for (Object entry : list(values, name)) {
      if (!(entry instanceof Map<?, ?> map)) {
        throw new MailFilterRefusedException("Each entry of " + McpToolUtils.toSnakeCase(name) + " is an object.");
      }
      entries.add(map);
    }
    return entries;
  }

  /**
   * @param value a value
   * @return its text, stripped, or null when absent or blank
   * @throws MailFilterRefusedException when it is a list or an object, a number the page
   *           that shows the card would round, or a text with characters that don't show
   */
  private static String text(Object value) {
    if (value instanceof Number number && !(isWhole(number) && Math.abs(number.longValue()) <= MAX_NUMBER)) {
      throw new MailFilterRefusedException("The number " + number + " is given where a text is expected: send it in quotes.");
    } else if (value instanceof String || value instanceof Number || value instanceof Boolean) {
      String text = value.toString().strip();
      if (hasHidden(text)) {
        throw new MailFilterRefusedException("A text holds characters that don't show, so the user couldn't check it: "
            + "send it without them.");
      }
      return text.isEmpty() ? null : text;
    } else if (value != null) {
      throw new MailFilterRefusedException("A list or an object is given where a text is expected.");
    }
    return null;
  }

  /**
   * @param number a number
   * @return whether it was read as a whole number that fits a long
   */
  private static boolean isWhole(Number number) {
    return number instanceof Integer || number instanceof Long;
  }

  /**
   * @param text a text
   * @return whether it holds a character that doesn't show, such as a change of the reading
   *         direction; a joiner after a character that is not ASCII, as in an emoji or in
   *         Persian, is part of the writing
   */
  private static boolean hasHidden(String text) {
    int previous = 0;
    for (int character : text.codePoints().toArray()) {
      boolean joiner = character == 0x200C || character == 0x200D;
      if (Character.getType(character) == Character.FORMAT
          && !(joiner && previous > 0x7F && Character.getType(previous) != Character.FORMAT)) {
        return true;
      }
      previous = character;
    }
    return false;
  }

  /**
   * @param values the arguments
   * @param name a flag's name
   * @return the flag, or null when absent
   * @throws MailFilterRefusedException when it is neither true nor false: the card and the
   *           call could read it differently
   */
  private static Boolean flag(Map<String, Object> values, String name) {
    Object value = values.get(name);
    if (value == null || value instanceof Boolean) {
      return (Boolean) value;
    }
    Boolean flag = value instanceof String text ? parsed(text.strip()) : null;
    if (flag == null && !(value instanceof String text && text.isBlank())) {
      throw new MailFilterRefusedException(McpToolUtils.toSnakeCase(name) + " is neither true nor false.");
    }
    return flag;
  }

  /**
   * @param text a flag's text
   * @return the flag, or null when it is neither true nor false
   */
  private static Boolean parsed(String text) {
    return "true".equalsIgnoreCase(text) ? Boolean.TRUE : "false".equalsIgnoreCase(text) ? Boolean.FALSE : null;
  }

}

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
import java.util.List;
import java.util.Map;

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

  /** The tool that creates a filter. */
  public static final String CREATE      = "create_mail_filter";

  /** The tool that turns a filter on or off. */
  public static final String SET_ENABLED = "set_mail_filter_enabled";

  /** The tool that deletes a filter. */
  public static final String DELETE      = "delete_mail_filter";

  /**
   * Reads a tool call's arguments, under the names the assistant sends or the ones the
   * tool's method receives. A value of another type than expected reads as absent, but an
   * entry of a list, which reads as an empty one so that it is refused.
   *
   * @param arguments the arguments, or null
   * @return the request
   */
  public static MailFilterRequest of(Map<String, Object> arguments) {
    Map<String, Object> values = arguments == null ? Map.of() : arguments;
    List<MailFilterConditionModel> conditions = new ArrayList<>();
    for (Map<?, ?> entry : entries(values.get("conditions"))) {
      conditions.add(new MailFilterConditionModel(text(entry.get("field")),
                                                  text(entry.get("operator")),
                                                  text(entry.get("value")),
                                                  text(entry.get("header"))));
    }
    List<MailFilterActionModel> actions = new ArrayList<>();
    for (Map<?, ?> entry : entries(values.get("actions"))) {
      actions.add(new MailFilterActionModel(text(entry.get("type")),
                                            text(entry.get("folder")),
                                            text(entry.get("category")),
                                            text(entry.get("address"))));
    }
    List<String> outputs = new ArrayList<>();
    if (value(values, "assistant_outputs", "assistantOutputs") instanceof List<?> list) {
      list.forEach(output -> outputs.add(text(output)));
    }
    return new MailFilterRequest(text(value(values, "filter_id", "filterId")),
                                 text(values.get("revision")),
                                 text(values.get("name")),
                                 flag(value(values, "match_all", "matchAll"), true),
                                 conditions,
                                 actions,
                                 text(value(values, "assistant_instruction", "assistantInstruction")),
                                 outputs,
                                 flag(value(values, "assistant_suggests_actions", "assistantSuggestsActions"), false),
                                 flag(value(values, "stop_processing", "stopProcessing"), false),
                                 text(values.get("enabled")) == null ? null : Boolean.valueOf(flag(values.get("enabled"), false)),
                                 flag(value(values, "mail_server_agreement", "mailServerAgreement"), false));
  }

  /**
   * @param values the arguments
   * @param sent the name the assistant sends
   * @param received the name the tool's method receives
   * @return the value under either name, or null
   */
  private static Object value(Map<String, Object> values, String sent, String received) {
    Object value = values.get(sent);
    return value == null ? values.get(received) : value;
  }

  /**
   * @param value a list argument
   * @return its entries as maps, an entry of another type as an empty map
   */
  private static List<Map<?, ?>> entries(Object value) {
    List<Map<?, ?>> entries = new ArrayList<>();
    if (value instanceof List<?> list) {
      list.forEach(entry -> entries.add(entry instanceof Map<?, ?> map ? map : Map.of()));
    }
    return entries;
  }

  /**
   * @param value a value
   * @return its text, stripped, or null when absent, blank or structured
   */
  private static String text(Object value) {
    if (value instanceof String || value instanceof Number || value instanceof Boolean) {
      String text = value.toString().strip();
      return text.isEmpty() ? null : text;
    }
    return null;
  }

  /**
   * @param value a boolean, or its text
   * @param defaultValue what an absent value reads as
   * @return the flag
   */
  private static boolean flag(Object value, boolean defaultValue) {
    String text = text(value);
    return text == null ? defaultValue : Boolean.parseBoolean(text);
  }

}

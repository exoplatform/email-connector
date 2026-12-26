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

import java.util.LinkedHashMap;
import java.util.Map;

import org.exoplatform.emailConnector.model.FilterAction;
import org.exoplatform.emailConnector.model.MailFilterActionModel;
import org.exoplatform.emailConnector.model.MailFilterConditionModel;
import org.exoplatform.emailConnector.model.ServerRule;
import org.exoplatform.emailConnector.utils.HiddenCharacters;
import org.exoplatform.emailConnector.service.filters.FilterConditionEvaluator;

/**
 * The names of the user's folders and categories.
 *
 * @param folders the folders' names by key
 * @param categories the categories' names by id
 * @param keys the categories' stable keys by id
 */
record MailFilterNames(Map<String, String> folders, Map<Long, String> categories, Map<Long, String> keys) {

  /**
   * These names, with the folders a server rule names by their path only.
   *
   * @param rule the rule
   * @return the names
   */
  MailFilterNames with(ServerRule rule) {
    Map<String, String> all = new LinkedHashMap<>(folders);
    rule.actions()
        .stream()
        .filter(action -> action.folderPath() != null)
        .forEach(action -> all.computeIfAbsent(action.folderKey(), key -> toldApart(action.folderPath())));
    return new MailFilterNames(all, categories, keys);
  }

  /**
   * @param path the full name of a folder that is none of the user's present ones
   * @return it, told from a present folder that has the same name
   */
  private String toldApart(String path) {
    return folders.values().stream().anyMatch(name -> HiddenCharacters.readAlike(name, path)) ? path + " (missing folder)" : path;
  }

  /**
   * @param name a category's name, or its stable key
   * @return its id, or null when it is none of the user's
   */
  Long categoryId(String name) {
    return name == null ? null
                        : categories.keySet()
                                    .stream()
                                    .filter(id -> HiddenCharacters.readAlike(categories.get(id), name) || name.equals(keys.get(id)))
                                    .findFirst()
                                    .orElse(null);
  }

  /**
   * @param name a category's name, or its stable key
   * @return its stable key, or null when it is none of the user's
   */
  String categoryKey(String name) {
    Long id = categoryId(name);
    return id == null ? null : keys.get(id);
  }

  /**
   * @param condition a condition
   * @return it with its category's name
   */
  MailFilterConditionModel condition(ServerRule.Condition condition) {
    String value = condition.value();
    if (FilterConditionEvaluator.CATEGORY.equals(condition.field())) {
      Long id = categoryId(value);
      value = id == null ? value : categories.get(id);
    }
    return new MailFilterConditionModel(condition.field(), condition.operator(), value, condition.header());
  }

  /**
   * @param action an action
   * @return it with its folder's and category's names, or their keys when unknown
   */
  MailFilterActionModel action(FilterAction action) {
    String folder = FilterAction.MOVE_TO_FOLDER.equals(action.type()) ? folders.getOrDefault(action.folderKey(), action.folderKey())
                                                                     : null;
    String category = action.categoryId() == null ? null
                                                  : categories.getOrDefault(action.categoryId(),
                                                                            String.valueOf(action.categoryId()));
    return new MailFilterActionModel(action.type(), folder, category, action.destination());
  }
}

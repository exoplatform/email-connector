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

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * One of the user's mail filters, as the filter tools return it (EXO-98315).
 *
 * @param filterId the handle to turn it on or off, or delete it; absent when the mail
 *          server gave none yet
 * @param revision what it does, as a short digest: a change is made only on the filter
 *          as it was read
 * @param name its name
 * @param enabled whether it runs
 * @param matchAll true when every condition must hold, false when any one is enough
 * @param conditions its conditions
 * @param actions its actions, but the assistant
 * @param assistantInstruction what its assistant is asked; absent without one
 * @param assistantOutputs what the assistant's answer may do
 * @param assistantSuggestsActions whether the assistant may suggest actions the user
 *          approves one by one
 * @param stopProcessing whether the filters after it are skipped on a mail it matched
 * @param runsOn MAIL_SERVER as mails arrive, or EXO after each sync
 * @param matches how many mails it matched, for a filter eXo runs
 * @param problem why eXo switched it off, when it did
 * @param provided whether it is the one the product provides, which can't be deleted
 */
@JsonInclude(value = Include.NON_EMPTY)
public record MailFilterModel(@JsonProperty("filter_id") String filterId,
                              String revision,
                              String name,
                              boolean enabled,
                              @JsonProperty("match_all") boolean matchAll,
                              List<MailFilterConditionModel> conditions,
                              List<MailFilterActionModel> actions,
                              @JsonProperty("assistant_instruction") String assistantInstruction,
                              @JsonProperty("assistant_outputs") List<String> assistantOutputs,
                              @JsonProperty("assistant_suggests_actions") Boolean assistantSuggestsActions,
                              @JsonProperty("stop_processing") boolean stopProcessing,
                              @JsonProperty("runs_on") String runsOn,
                              Long matches,
                              String problem,
                              Boolean provided) {
}

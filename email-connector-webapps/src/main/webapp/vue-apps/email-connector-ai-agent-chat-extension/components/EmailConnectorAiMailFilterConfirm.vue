<!--
 Copyright (C) 2026 eXo Platform SAS.

 This program is free software: you can redistribute it and/or modify
 it under the terms of the GNU Affero General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 This program is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU Affero General Public License for more details.

 You should have received a copy of the GNU Affero General Public License
 along with this program. If not, see <http://www.gnu.org/licenses/>.
-->
<template>
  <div
    :aria-busy="String(loading)"
    class="text-body text-break"
    style="min-width: 0;">
    <v-progress-circular
      v-if="loading"
      :aria-label="$t('AiAgentChat.mailFilter.loading')"
      size="16"
      width="2"
      color="primary"
      indeterminate />
    <div v-else-if="!card" role="alert">
      {{ $t(outdated ? 'AiAgentChat.mailFilter.changedOrDeleted' : 'AiAgentChat.mailFilter.notShown') }}
    </div>
    <template v-else>
      <div>{{ $t(`AiAgentChat.mailFilter.question.${action}`) }}</div>
      <div style="white-space: pre-wrap;">{{ $t('AiAgentChat.mailFilter.name', {0: filter.name}) }}</div>
      <div class="mt-2">{{ $t(filter.match_all ? 'AiAgentChat.mailFilter.when.all' : 'AiAgentChat.mailFilter.when.any') }}</div>
      <ul class="ps-4">
        <li
          v-for="(condition, index) in filter.conditions"
          :key="`condition-${index}`"
          style="line-height: inherit;">
          <span style="white-space: pre-wrap;">{{ conditionLabel(condition) }}</span>
        </li>
      </ul>
      <div class="mt-2">{{ $t('AiAgentChat.mailFilter.then') }}</div>
      <ul class="ps-4">
        <li v-if="assisted" style="line-height: inherit;">
          {{ $t('AiAgentChat.mailFilter.assistant') }}
          <div
            v-if="filter.assistant_instruction"
            style="white-space: pre-wrap; max-height: 160px; overflow: auto;"
            tabindex="0"><span class="text-subtitle">{{ filter.assistant_instruction }}</span></div>
          <div v-if="outputs">
            <span class="text-subtitle">{{ $t('AiAgentChat.mailFilter.assistant.outputs', {0: outputs}) }}</span>
          </div>
          <div v-if="filter.assistant_suggests_actions">
            <span class="text-subtitle">{{ $t('AiAgentChat.mailFilter.assistant.proposes') }}</span>
          </div>
        </li>
        <li
          v-for="(filterAction, index) in filter.actions"
          :key="`action-${index}`"
          style="line-height: inherit;">
          <span style="white-space: pre-wrap;">{{ actionLabel(filterAction) }}</span>
        </li>
        <li v-if="filter.stop_processing" style="line-height: inherit;">{{ $t('AiAgentChat.mailFilter.stop') }}</li>
      </ul>
      <div v-if="action === 'create' && !filter.enabled" class="mt-2">
        {{ $t('AiAgentChat.mailFilter.createdOff') }}
      </div>
      <template v-if="warns">
        <div
          v-for="warning in warnings"
          :key="warning"
          class="d-flex align-start mt-2">
          <v-icon
            size="16"
            class="error--text flex-shrink-0 mt-1 me-2"
            aria-hidden="true">
            fa-exclamation-triangle
          </v-icon>
          <span>{{ warning }}</span>
        </div>
      </template>
      <div v-if="previewLabel" class="mt-2">
        <span class="text-subtitle">{{ previewLabel }}</span>
      </div>
      <div v-if="action === 'delete'" class="mt-2">
        {{ $t('AiAgentChat.mailFilter.deletedLeaves') }}
      </div>
      <div v-if="card.agreementAsked" class="mt-4">
        <div
          class="font-weight-bold"
          role="heading"
          aria-level="3">
          {{ $t('AiAgentChat.mailFilter.agreement.title') }}
        </div>
        <div>{{ $t('AiAgentChat.mailFilter.agreement') }}</div>
      </div>
      <div
        v-if="changed"
        class="mt-2"
        role="alert">
        {{ $t('AiAgentChat.mailFilter.changedSince') }}
      </div>
    </template>
  </div>
</template>
<script>
import { agreeToMailFilter, getMailFilterCard } from '../js/MailFilterCardService.js';

/**
 * The approval card of the mail filter tools (EXO-98315). It shows the filter as the
 * server reads the call, never the assistant's own words; every value is text. While the
 * filter can't be read, Confirm is disabled.
 */
export default {
  props: {
    toolExecution: {
      type: Object,
      default: null,
    },
  },
  data: () => ({
    card: null,
    loading: true,
    changed: false,
    /** Whether the filter is no longer as the assistant read it: the call can't be made. */
    outdated: false,
  }),
  computed: {
    // The tool's name comes as the method's or in snake case.
    toolName() {
      return String(this.toolExecution?.toolName || '').replace(/[A-Z]/g, character => `_${character.toLowerCase()}`);
    },
    action() {
      if (this.toolName === 'create_mail_filter') {
        return 'create';
      } else if (this.toolName === 'delete_mail_filter') {
        return 'delete';
      }
      return this.filter.enabled ? 'enable' : 'disable';
    },
    filter() {
      return this.card?.filter || {};
    },
    // An assistant is shown whatever it is asked: a blank text is left out of the card's data.
    assisted() {
      return !!this.filter.assistant_instruction || typeof this.filter.assistant_suggests_actions === 'boolean';
    },
    warns() {
      return this.action === 'create' || this.action === 'enable';
    },
    outputs() {
      return (this.filter.assistant_outputs || []).map(output => this.$t(`AiAgentChat.mailFilter.output.${output}`)).join(', ');
    },
    warnings() {
      return (this.filter.actions || []).flatMap(action => {
        if (action.type === 'FORWARD') {
          return [this.$t('AiAgentChat.mailFilter.warning.forward', {0: action.address})];
        } else if (action.type === 'DELETE') {
          return [this.$t('AiAgentChat.mailFilter.warning.delete')];
        } else if (action.type === 'MARK_JUNK') {
          return [this.$t('AiAgentChat.mailFilter.warning.junk')];
        }
        return [];
      });
    },
    previewLabel() {
      const preview = this.card?.preview;
      if (!preview) {
        return null;
      } else if (preview.notPreviewable?.length) {
        return this.$t('AiAgentChat.mailFilter.preview.notPreviewable');
      }
      if (!preview.total) {
        return this.$t(this.filter.enabled ? 'AiAgentChat.mailFilter.preview.none' : 'AiAgentChat.mailFilter.preview.none.off');
      }
      const label = `AiAgentChat.mailFilter.preview.${preview.approximate ? 'approximate' : 'exact'}`;
      return this.$t(preview.scanned === 1 ? `${label}.one` : label, {0: preview.total, 1: preview.scanned});
    },
  },
  created() {
    this.readCard().then(card => this.show(card)).finally(() => this.loading = false);
  },
  methods: {
    /**
     * Reads what the call would do.
     *
     * @returns {Promise<object|null>} the card's data, null when it can't be read
     */
    readCard() {
      return getMailFilterCard(this.toolName, this.toolExecution?.toolInput || {})
        .then(card => {
          this.outdated = false;
          return card;
        })
        .catch(error => {
          this.outdated = !!error?.outdated;
          return null;
        });
    },
    /**
     * Shows the card, and tells the page that holds it whether there is nothing to confirm:
     * a card mounted again may be read this time.
     *
     * @param {object|null} card the card's data, null when it can't be read
     * @returns {void}
     */
    show(card) {
      this.card = card;
      this.$emit('unreadable', card ? null : this.toolExecution?.id);
    },
    /**
     * Whether approving still does what the card shows: reads it again, and shows the
     * new state instead of confirming when it changed. Only reads: the user may still
     * cancel meanwhile.
     *
     * @returns {Promise<boolean>} true when the call may be confirmed
     */
    async readyToConfirm() {
      if (this.loading) {
        return false;
      }
      const shown = this.card;
      const card = await this.readCard();
      const same = !!shown && !!card
        && this.approved(shown) === this.approved(card)
        && (shown.agreementAsked || !card.agreementAsked);
      this.show(card);
      this.changed = !same;
      return same;
    },
    /**
     * Records the agreement the card asks for, once the user's Confirm can't be taken back
     * by a Cancel. The assistant's call never gives it: without it, the call is refused.
     *
     * @returns {Promise<boolean>} true when the call may be confirmed
     */
    async beforeConfirm() {
      if (!this.card?.agreementAsked) {
        return !!this.card;
      }
      try {
        await agreeToMailFilter(this.toolName, this.toolExecution?.toolInput || {});
        return true;
      } catch (error) {
        this.outdated = !!error?.outdated;
        this.show(null);
        return false;
      }
    },
    /**
     * @param {object} card a card's data
     * @returns {string} what approving it agrees to: not the filter's activity, which each
     *          new mail may change
     */
    approved(card) {
      return JSON.stringify({...card.filter, matches: null, problem: null});
    },
    /**
     * @param {object} condition a condition
     * @returns {string} it in words
     */
    conditionLabel(condition) {
      const field = condition.field === 'HEADER' ? condition.header : this.$t(`AiAgentChat.mailFilter.field.${condition.field}`);
      if (condition.operator === 'MATCHES_DOMAIN') {
        return this.$t(`AiAgentChat.mailFilter.condition.domain.${condition.field}`, {0: condition.value});
      }
      const operator = this.$t(`AiAgentChat.mailFilter.operator.${condition.operator}`);
      if (condition.operator === 'IS_TRUE' || condition.operator === 'IS_FALSE') {
        return this.$t('AiAgentChat.mailFilter.condition.flag', {0: field, 1: operator});
      }
      const value = condition.field === 'MESSAGE_SIZE' ? this.$t('AiAgentChat.mailFilter.size', {0: condition.value}) : condition.value;
      return this.$t('AiAgentChat.mailFilter.condition.text', {0: field, 1: operator, 2: value});
    },
    /**
     * @param {object} action an action
     * @returns {string} it in words
     */
    actionLabel(action) {
      return this.$t(`AiAgentChat.mailFilter.action.${action.type}`, {0: action.folder || action.category || action.address || ''});
    },
  },
};
</script>

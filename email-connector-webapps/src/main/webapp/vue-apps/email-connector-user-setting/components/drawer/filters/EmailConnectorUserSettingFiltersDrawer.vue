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
  <!-- The filters drawer (EXO-90652, EXO-90654): the user's mail filters in one list,
       wherever they run -- on the mail server as mail arrives, or in eXo after its sync --
       and the one form of a filter in place of the list while it is edited. Where a
       filter runs is not the user's choice: the server decides it on save, from what the
       mail server can do. The server's rules are read live on every opening -- eXo keeps
       no copy -- with the state the server is in and its one action; eXo's are read from
       eXo, so a server that cannot be reached never hides them. Opened by the root event
       OPEN_FILTERS_DRAWER_EVENT from the Settings row, and from the mailbox's "Create a
       filter from this mail" with the rule it suggests; by the document event
       OPEN_FILTERS_DRAWER_DOCUMENT_EVENT from another app of the page. -->
  <div>
    <exo-drawer
      id="userSettingFiltersDrawer"
      ref="filtersDrawer"
      v-model="drawer"
      :loading="loading || saving || applying || listLoading"
      :autofocus="autofocus"
      right
      allow-expand
      @expand-updated="expanded = $event">
      <template #title>
        <span>{{ title }}</span>
      </template>
      <!-- A new filter is added from the header, as the platform's list drawers do
           (gamification ProgramsOverviewListDrawer, this add-on's folders drawer). -->
      <template v-if="!editing" #titleIcons>
        <v-btn
          :disabled="saving || loading"
          :title="$t('UserSettings.emailConnector.filters.new')"
          :aria-label="$t('UserSettings.emailConnector.filters.new')"
          icon
          @click="edit(null)">
          <v-icon size="18">fas fa-plus</v-icon>
        </v-btn>
      </template>
      <template #content>
        <div class="pa-4">
          <template v-if="!editing">
            <!-- The one-off pass a filter eXo runs is offered once it is created: once,
                 over the mail eXo keeps of the inbox, the assistant only when asked. With a
                 filter shown in the list, however far down, it stays in sight. -->
            <div
              v-if="created"
              :class="highlighted && 'position-sticky z-index-two white'"
              class="filters-apply-question mb-4"
              style="top: 0;">
              <v-alert
                type="info"
                class="text-body-2 mb-0"
                dense
                text>
                <div>{{ $t('UserSettings.emailConnector.filters.exo.apply.message') }}</div>
                <!-- The info alert makes its content dark-themed (a white label) and the
                     platform paints every input slot of a drawer white: the checkbox is
                     forced light, on the alert's own background. -->
                <v-checkbox
                  v-if="createdHasAgent"
                  v-model="applyWithAgent"
                  background-color="transparent"
                  class="mt-2"
                  light
                  dense
                  hide-details>
                  <template #label>
                    <span class="text-body-2 text-color">{{ $t('UserSettings.emailConnector.filters.exo.apply.withAgent') }}</span>
                  </template>
                </v-checkbox>
                <div class="d-flex justify-end mt-2">
                  <v-btn
                    class="me-2"
                    color="primary"
                    text
                    small
                    @click="created = null">
                    {{ $t('UserSettings.emailConnector.filters.exo.apply.later') }}
                  </v-btn>
                  <v-btn
                    :loading="applying"
                    class="btn btn-primary"
                    small
                    @click="applyCreated">
                    {{ $t('UserSettings.emailConnector.filters.exo.apply.ok') }}
                  </v-btn>
                </div>
              </v-alert>
            </div>
            <div
              v-if="highlightMissing"
              class="text-subtitle mb-4"
              role="status">
              {{ $t('UserSettings.emailConnector.filters.highlight.missing') }}
            </div>
            <!-- While the server is read, the drawer's own bar under its title says so. -->
            <template v-if="!loading || group">
              <div
                v-if="groupError"
                class="error--text mb-4"
                role="alert">
                {{ groupError }}
              </div>
              <div v-else-if="!serverFilters && !exoDisabled" class="text-subtitle mb-4">
                {{ exoOnlyMessage }}
              </div>
            </template>
            <v-alert
              v-if="stateMessage"
              type="warning"
              class="text-body-2 mb-4"
              dense
              text>
              <div>{{ stateMessage }}</div>
              <div v-if="stateAction" class="d-flex justify-end mt-2">
                <v-btn
                  :loading="saving"
                  class="btn"
                  small
                  @click="stateAction.run">
                  {{ stateAction.label }}
                </v-btn>
              </div>
            </v-alert>
            <v-alert
              v-if="error"
              type="error"
              class="text-body-2 mb-4"
              dense
              text>
              {{ error }}
            </v-alert>
            <div
              v-if="foreignMessage"
              class="text-subtitle mb-4">
              {{ foreignMessage }}
            </div>
            <email-connector-user-setting-filter-list
              v-if="drawer"
              :key="listKey"
              :server-rules="supported && group ? group.rules : null"
              :folders="folders"
              :server-filters="serverFilters"
              :expanded="expanded"
              :highlighted="highlighted"
              :keyboard="keyboard"
              @edit="edit"
              @changed="read"
              @loading="listLoading = $event"
              @exo-disabled="exoDisabled = true" />
          </template>
          <template v-else>
            <v-alert
              v-if="error"
              type="error"
              class="text-body-2 mb-4"
              dense
              text>
              {{ error }}
            </v-alert>
            <email-connector-user-setting-filter-form
              :key="formKey"
              :filter="editing.item"
              :capabilities="supported ? group.capabilities : null"
              :capabilities-unknown="!!groupError"
              :exo-disabled="exoDisabled"
              :folders="folders"
              @change="formValue = $event" />
          </template>
        </div>
      </template>
      <template #footer>
        <div class="d-flex align-center justify-end">
          <template v-if="editing">
            <v-btn class="btn" @click="backToList">
              {{ $t('UserSettings.emailConnector.userSetting.drawer.cancel') }}
            </v-btn>
            <v-btn
              :disabled="!formValue || !formValue.valid"
              :loading="saving"
              class="btn btn-primary ms-5"
              @click="submit">
              {{ $t('UserSettings.emailConnector.filters.form.save') }}
            </v-btn>
          </template>
          <v-btn
            v-else
            class="btn"
            @click="drawer = false">
            {{ $t('UserSettings.emailConnector.filters.close') }}
          </v-btn>
        </div>
      </template>
    </exo-drawer>
    <exo-confirm-dialog
      ref="consentDialog"
      :title="$t('UserSettings.emailConnector.filters.consent.title')"
      :message="$t('UserSettings.emailConnector.filters.consent.message')"
      :ok-label="$t('UserSettings.emailConnector.filters.consent.ok')"
      :cancel-label="$t('UserSettings.emailConnector.userSetting.drawer.cancel')"
      @ok="save(true)" />
    <exo-confirm-dialog
      ref="republishDialog"
      :title="$t('UserSettings.emailConnector.filters.republish')"
      :message="$t('UserSettings.emailConnector.filters.republish.message')"
      :ok-label="$t('UserSettings.emailConnector.filters.republish')"
      :cancel-label="$t('UserSettings.emailConnector.userSetting.drawer.cancel')"
      @ok="publish(true)" />
  </div>
</template>

<script>
import { CLOSE_FILTERS_DRAWER_EVENT, OPEN_FILTERS_DRAWER_DOCUMENT_EVENT, OPEN_FILTERS_DRAWER_EVENT, filtersMessage, holdsFilters, moveFocus, notifyFiltersUpdated } from '../../../js/EmailConnectorFilters.js';
import { buildFolderTree } from '../../../../email-connector-mail-box/js/EmailConnectorFolderTree.js';
import { folderPath } from '../../../../email-connector-mail-box/js/EmailConnectorMailBoxService.js';

/** The refusal of a deployment that switched server rules off: not an error, eXo runs every filter. */
const RULES_DISABLED = 'emailConnector.rules.disabled';

/** The refusal of a server write the user has not consented to yet. */
const CONSENT_REQUIRED = 'emailConnector.rules.consentRequired';

export default {
  data: () => ({
    drawer: false,
    // Whether the drawer is expanded with the platform's own header action: the list
    // then lays a filter's statistics on one line.
    expanded: false,
    group: null,
    // Why the server group could not be read, or null.
    groupError: null,
    // Whether the deployment switched eXo's filters off: only server filters remain.
    exoDisabled: false,
    loading: false,
    // Whether the list below reads eXo's filters, shown in the drawer's own bar.
    listLoading: false,
    saving: false,
    error: null,
    folders: [],
    // The filter being edited, {item} with item null or a prefill for a new one; null on
    // the list.
    editing: null,
    // Bumped on every edit, so the form fills again.
    formKey: 1,
    // The form's last {value, valid, kind}.
    formValue: null,
    // Bumped to read eXo's filters again.
    listKey: 1,
    // The filter eXo runs just created, while its one-off pass is offered.
    created: null,
    // Whether the one-off pass also queues the assistant.
    applyWithAgent: false,
    applying: false,
    // The key, in the list, of the filter the drawer was opened on, or null.
    highlighted: null,
    // Whether that filter is not in the list any more, or not as it was.
    highlightMissing: false,
    // Whether the drawer takes the focus once open: not when a filter to show will.
    autofocus: true,
    // Whether the drawer was opened with the keyboard.
    keyboard: false,
    // Counts the openings: what an earlier one was still reading changes nothing.
    openings: 0,
  }),
  computed: {
    /**
     * The drawer's title: the list's, or the form's.
     *
     * @returns {String} the localized title
     */
    title() {
      if (!this.editing) {
        return this.$t('UserSettings.emailConnector.filters.title');
      }
      return this.editing.item && (this.editing.item.ref || this.editing.item.id)
        ? this.$t('UserSettings.emailConnector.filters.form.editTitle')
        : this.$t('UserSettings.emailConnector.filters.form.newTitle');
    },
    /**
     * Whether the filter just created runs an assistant.
     *
     * @returns {Boolean} true with an AGENT action
     */
    createdHasAgent() {
      return (this.created?.actions || []).some(action => action.type === 'AGENT');
    },
    /**
     * Whether the mail server lets eXo manage its rules.
     *
     * @returns {Boolean} true when the engine can publish
     */
    supported() {
      return !!this.group?.capabilities?.supported;
    },
    /**
     * Whether a filter may run on the mail server: its engine publishes, and runs a rule
     * action or eXo's keyword. False for an engine that publishes only the automatic
     * reply.
     *
     * @returns {Boolean} true when the server holds filters
     */
    serverFilters() {
      return this.supported && holdsFilters(this.group.capabilities);
    },
    /**
     * Why every filter runs in eXo: the line the engine's reason code has in the bundle
     * (UserSettings.emailConnector.filters.exoOnly.reason.<code>, shipped by whoever
     * produces that code); else not available yet from eXo, for an engine that publishes
     * only the automatic reply; else a mail server that does not let eXo manage its rules.
     *
     * @returns {String} the localized line
     */
    exoOnlyMessage() {
      const capabilities = this.group?.capabilities;
      const reasonKey = `UserSettings.emailConnector.filters.exoOnly.reason.${capabilities?.reasonCode}`;
      if (capabilities?.reasonCode && this.$te(reasonKey)) {
        return this.$t(reasonKey);
      }
      return this.$t(capabilities?.supported ? 'UserSettings.emailConnector.filters.exoOnly.notYet' : 'UserSettings.emailConnector.filters.exoOnly');
    },
    /**
     * What the user must know about the server's state.
     *
     * @returns {String} the localized message, or null
     */
    stateMessage() {
      if (!this.supported) {
        return null;
      }
      switch (this.group.state) {
      case 'INACTIVE':
        return this.group.foreignScriptName
          ? this.$t('UserSettings.emailConnector.filters.state.inactive.named', { 0: this.group.foreignScriptName })
          : this.$t('UserSettings.emailConnector.filters.state.inactive');
      case 'MODIFIED':
        return this.group.foreignScriptName
          ? this.$t('UserSettings.emailConnector.filters.state.wrapperModified', { 0: this.group.foreignScriptName })
          : this.$t('UserSettings.emailConnector.filters.state.modified');
      case 'UNREADABLE':
        return this.$t('UserSettings.emailConnector.filters.state.unreadable');
      default:
        return null;
      }
    },
    /**
     * The one action the state offers.
     *
     * @returns {Object} {label, run}, or null
     */
    stateAction() {
      if (!this.supported) {
        return null;
      }
      switch (this.group.state) {
      case 'INACTIVE':
        return { label: this.$t('UserSettings.emailConnector.filters.reactivate'), run: () => this.publish(false) };
      case 'MODIFIED':
        // A wrapper another client changed cannot be rewritten: the script it included
        // is no longer known. The user repairs it in that client.
        return this.group.foreignScriptName
          ? null
          : { label: this.$t('UserSettings.emailConnector.filters.republish'), run: () => this.$refs.republishDialog.open() };
      default:
        return null;
      }
    },
    /**
     * The line about another client's script the server also runs, first.
     *
     * @returns {String} the localized line, or null
     */
    foreignMessage() {
      return this.supported && this.group.state === 'OWN' && this.group.foreignScriptName
        ? this.$t('UserSettings.emailConnector.filters.foreign', { 0: this.group.foreignScriptName })
        : null;
    },
  },
  created() {
    this.$root.$on(OPEN_FILTERS_DRAWER_EVENT, this.open);
    this.$root.$on(CLOSE_FILTERS_DRAWER_EVENT, this.close);
    document.addEventListener(OPEN_FILTERS_DRAWER_DOCUMENT_EVENT, this.openFromPage);
  },
  beforeDestroy() {
    this.$root.$off(OPEN_FILTERS_DRAWER_EVENT, this.open);
    this.$root.$off(CLOSE_FILTERS_DRAWER_EVENT, this.close);
    document.removeEventListener(OPEN_FILTERS_DRAWER_DOCUMENT_EVENT, this.openFromPage);
  },
  methods: {
    /**
     * Closes the drawer: a matched mail was opened from a filter's log drawer, and the
     * mailbox's reader is what the user goes to.
     *
     * @returns {void}
     */
    close() {
      this.drawer = false;
    },
    /**
     * Opens the drawer from another app of the page, on the form of the rule it names
     * when that rule is still one of the user's, else on the list, showing the filter it
     * asks to highlight; tells the sender it was opened.
     *
     * @param {CustomEvent} event - its detail {filterId, highlight, handled}
     * @returns {void}
     */
    openFromPage(event) {
      // one drawer answers: the settings' and the mailbox's both listen on one page
      if (!event?.detail || event.detail.handled) {
        return;
      }
      event.detail.handled = true;
      this.open({ highlight: event.detail.highlight });
      const filterId = Number(event?.detail?.filterId);
      if (!filterId) {
        return;
      }
      this.$emailConnectorUserSettingService.getExoFilters()
        .then(filters => {
          const filter = (filters || []).find(candidate => Number(candidate?.id) === filterId);
          if (filter && this.drawer && !this.editing) {
            this.edit(filter);
          }
        })
        .catch(() => {
          // the list is shown, the rule's form is not: nothing else to do
        });
    },
    /**
     * Opens the drawer on the list, read again, and the folders a filter may file into.
     * With the rule a mail suggests, opens straight on its form; with a filter to
     * highlight, shows it in the list.
     *
     * @param {Object} [options] - {prefill: {name, matchAll, conditions, subjectSuggestion},
     *   highlight: {ref, name, keyboard}}, keyboard true when the user came with it
     * @returns {void}
     */
    open(options) {
      this.editing = null;
      // A list closed while it read never says it stopped: the new one will.
      this.listLoading = false;
      this.error = null;
      this.created = null;
      this.highlighted = null;
      this.highlightMissing = false;
      this.keyboard = !!options?.highlight?.keyboard;
      this.autofocus = !options?.highlight?.ref;
      this.openings++;
      this.exoDisabled = false;
      this.drawer = true;
      this.listKey++;
      const prefill = options?.prefill || null;
      const reading = this.read().then(() => {
        if (prefill) {
          this.edit(prefill);
        }
      });
      if (options?.highlight?.ref) {
        this.highlight(options.highlight, reading);
      }
      this.$emailConnectorUserSettingService.getMailFolders(false)
        .then(list => {
          // A nested folder by its path (EXO-90839): two "2024" folders under two parents
          // are two different targets. In tree order, a folder before those inside it.
          this.folders = buildFolderTree((list?.folders || [])
            .filter(folder => folder.key === 'ARCHIVE' || (folder.type === 'CUSTOM' && folder.syncEnabled && !folder.missing)))
            .map(row => row.folder)
            .map(folder => ({
              key: folder.key,
              label: folder.key === 'ARCHIVE' ? this.$t('UserSettings.emailConnector.filters.form.moveTo.archive') : folderPath(folder, list?.folders) || folder.displayName,
            }));
        })
        .catch(() => this.folders = []);
    },
    /**
     * Shows one filter in the list, as it is now, and offers to apply it to the mail
     * already in the inbox when eXo runs it, it is switched on and it never was. An eXo
     * filter is known by its id, whatever its name became. The mail server may give a
     * deleted filter's reference to another one: a server filter must also have kept its
     * name.
     *
     * @param {Object} target - {ref, name}, ref being exo:<id> or server:<ref>
     * @param {Promise<void>} reading - the read of the server group under way
     * @returns {Promise<void>} resolved once shown, or once it is known to be missing
     */
    highlight(target, reading) {
      const opening = this.openings;
      const [, origin, ref] = /^(exo|server):(.+)$/.exec(target.ref) || [];
      const search = origin === 'exo'
        ? this.$emailConnectorUserSettingService.getExoFilters()
          .then(filters => (filters || []).find(filter => String(filter.id) === ref))
        : reading.then(() => {
          if (this.groupError) {
            throw new Error(this.groupError);
          }
          return (this.group?.rules || []).find(rule => rule.ref === ref && rule.name === target.name);
        });
      return search
        .then(filter => {
          if (opening !== this.openings || !this.drawer || this.editing) {
            return;
          }
          this.highlighted = filter ? `${origin}-${ref}` : null;
          this.highlightMissing = !filter;
          if (!filter) {
            this.focusDrawer();
          }
          if (origin === 'exo' && filter?.enabled && !filter.applied) {
            this.created = filter;
            this.applyWithAgent = false;
          }
        })
        .catch(() => {
          // the drawer says what could not be read
          if (opening === this.openings && this.drawer) {
            this.focusDrawer();
          }
        });
    },
    /**
     * Gives the focus to the drawer, which left it to a filter that is not shown.
     *
     * @returns {void}
     */
    focusDrawer() {
      moveFocus(this.$refs.filtersDrawer?.$el, this.keyboard);
    },
    /**
     * Reads the server group; a deployment without server rules is no error.
     *
     * @returns {Promise<void>} resolved once read, or once the refusal is shown
     */
    read() {
      this.loading = true;
      return this.$emailConnectorUserSettingService.getServerFilters()
        .then(group => {
          this.group = group;
          this.groupError = null;
        })
        .catch(error => {
          this.group = null;
          this.groupError = error?.message === RULES_DISABLED ? null : filtersMessage(this.$t.bind(this), error);
        })
        .finally(() => this.loading = false);
    },
    /**
     * Shows the form of a filter of the list, or of a new one. The question about the
     * filter the drawer was opened on goes with its highlight, which says which one it is.
     *
     * @param {Object} item - the filter, a prefill, or null
     * @returns {void}
     */
    edit(item) {
      this.error = null;
      if (this.highlighted) {
        this.created = null;
      }
      this.highlighted = null;
      this.highlightMissing = false;
      this.formValue = null;
      this.editing = { item };
      this.formKey++;
    },
    /**
     * Leaves the form for the list, nothing saved.
     *
     * @returns {void}
     */
    backToList() {
      this.editing = null;
      this.error = null;
    },
    /**
     * Saves the form, after the one-time consent when the filter writes on the mail
     * server and the user never gave it.
     *
     * @returns {void}
     */
    submit() {
      if (!this.formValue?.valid) {
        return;
      }
      if (this.formValue.kind === 'EXO' || this.group?.consented) {
        this.save(false);
      } else {
        this.$refs.consentDialog.open();
      }
    },
    /**
     * Saves the edited filter through the one entry point, which decides where it runs
     * and moves it when that changed. After creating a filter eXo runs, offers to apply
     * it to the mail already in the inbox.
     *
     * @param {Boolean} consent - whether the user just agreed that eXo manages rules on
     *   their mail server
     * @returns {Promise<void>} resolved once saved, or once the refusal is shown
     */
    save(consent) {
      const item = this.editing?.item;
      let origin = null;
      if (item?.kind === 'SERVER' && item.ref) {
        origin = { ref: item.ref };
      } else if (item?.id) {
        origin = { id: item.id };
      }
      this.saving = true;
      this.error = null;
      return this.$emailConnectorUserSettingService.saveRoutedFilter(this.formValue.value, origin, { consent })
        .then(filter => {
          notifyFiltersUpdated();
          const saved = filter?.kind === 'SERVER' ? 'UserSettings.emailConnector.filters.saved' : 'UserSettings.emailConnector.filters.exo.saved';
          this.$root.$emit('alert-message', this.$t(saved), 'success');
          this.editing = null;
          this.listKey++;
          this.read();
          if (!origin && filter?.id && filter.enabled) {
            this.created = filter;
            this.applyWithAgent = false;
          }
        })
        .catch(error => {
          if (!consent && error?.message === CONSENT_REQUIRED) {
            // The form could not tell the filter writes on the mail server (its answer was
            // unknown when the drawer opened): the consent is asked now.
            this.$refs.consentDialog.open();
          } else {
            this.error = filtersMessage(this.$t.bind(this), error);
          }
        })
        .finally(() => this.saving = false);
    },
    /**
     * Applies the filter just created to the mail already in the inbox, once.
     *
     * @returns {Promise<void>} resolved once applied, or once the refusal is shown
     */
    applyCreated() {
      const filter = this.created;
      if (!filter) {
        return Promise.resolve();
      }
      this.applying = true;
      return this.$emailConnectorUserSettingService.applyExoFilter(filter.id, this.createdHasAgent && this.applyWithAgent)
        .then(report => {
          this.created = null;
          this.$root.$emit('alert-message',
            this.$t('UserSettings.emailConnector.filters.exo.apply.done', { 0: report?.matched || 0, 1: report?.queued || 0 }),
            'success');
          this.listKey++;
        })
        .catch(error => this.$root.$emit('alert-message', filtersMessage(this.$t.bind(this), error), 'error'))
        .finally(() => this.applying = false);
    },
    /**
     * Re-activates, or re-publishes, the filters eXo manages on the server.
     *
     * @param {Boolean} republish - overwrite an edit made outside eXo
     * @returns {Promise<void>} resolved once written, or once the refusal is shown
     */
    publish(republish) {
      this.saving = true;
      this.error = null;
      return this.$emailConnectorUserSettingService.publishServerFilters(republish)
        .then(group => {
          this.group = { ...group, capabilities: group?.capabilities || this.group?.capabilities };
          notifyFiltersUpdated();
          this.$root.$emit('alert-message', this.$t('UserSettings.emailConnector.filters.saved'), 'success');
        })
        .catch(error => {
          this.error = filtersMessage(this.$t.bind(this), error);
          this.read();
        })
        .finally(() => this.saving = false);
    },
  },
};
</script>

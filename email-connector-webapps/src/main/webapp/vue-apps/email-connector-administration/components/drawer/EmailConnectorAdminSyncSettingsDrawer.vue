<!--
Copyright (C) 2025 eXo Platform SAS.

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
<!--
The single place every mailbox sync setting lives: the mailbox cache size
(moved in from its former standalone row), the sync period of the active
mailboxes, the tiering and executor rows (the inactive period, the activity
threshold, the executor size and its status line — in
EmailConnectorAdminSyncTieringRows, extracted only for size, EXO-89947) and
the three folder kill switches. Each control saves on change, like the row it replaces
did — there is no drawer-wide Save, because there is nothing to batch: every
setting is independent and administration-wide. The two settings whose change
has a real cost (cache size, sync period) confirm before saving; the switches
do not, because turning one off only stops a READ (see their subtitles).
-->
<template>
  <exo-drawer
    id="emailConnectorSyncSettingsDrawer"
    ref="emailConnectorSyncSettingsDrawer"
    right
    allow-expand
    @closed="close">
    <template #title>
      <span>{{ $t('emailConnector.admin.syncSettings.drawer.title') }}</span>
    </template>
    <template v-if="drawerOpened" #content>
      <div class="mx-5 mt-5">
        <v-list-item dense class="px-0">
          <v-list-item-content class="py-0">
            <v-list-item-title>
              {{ $t('emailConnector.admin.cacheSize.title') }}
            </v-list-item-title>
            <v-list-item-subtitle class="text-wrap text-light-color">
              {{ $t('emailConnector.admin.cacheSize.subtitle') }}
            </v-list-item-subtitle>
          </v-list-item-content>
          <v-list-item-action class="my-0">
            <v-select
              ref="cacheSizeSelect"
              :value="cacheSizeShown"
              :items="cacheSizeOptions"
              :loading="savingCacheSize"
              :disabled="savingCacheSize"
              dense
              outlined
              hide-details
              class="flex-grow-0"
              style="max-width: 120px"
              @input="releaseFocusOfOpenList($refs.cacheSizeSelect)"
              @change="confirmCacheSizeChange" />
          </v-list-item-action>
        </v-list-item>
        <v-list-item dense class="px-0 mt-6">
          <v-list-item-content class="py-0">
            <v-list-item-title>
              {{ $t('emailConnector.admin.syncSettings.period.title') }}
            </v-list-item-title>
            <v-list-item-subtitle class="text-wrap text-light-color">
              {{ $t('emailConnector.admin.syncSettings.period.subtitle') }}
            </v-list-item-subtitle>
          </v-list-item-content>
          <v-list-item-action class="my-0">
            <v-select
              ref="syncPeriodSelect"
              :value="syncPeriodShown"
              :items="syncPeriodOptions"
              :loading="savingSyncPeriod"
              :disabled="savingSyncPeriod"
              dense
              outlined
              hide-details
              class="flex-grow-0"
              style="max-width: 120px"
              @input="releaseFocusOfOpenList($refs.syncPeriodSelect)"
              @change="confirmSyncPeriodChange" />
          </v-list-item-action>
        </v-list-item>
        <email-connector-admin-sync-tiering-rows :active-period="syncPeriod" />
        <v-list-item dense class="px-0 height-auto mt-6">
          <v-list-item-content class="py-0">
            <v-list-item-title>
              {{ $t('emailConnector.admin.syncSettings.trash.title') }}
            </v-list-item-title>
            <v-list-item-subtitle class="text-wrap text-light-color">
              {{ $t('emailConnector.admin.syncSettings.trash.subtitle') }}
            </v-list-item-subtitle>
          </v-list-item-content>
          <v-list-item-action class="my-0">
            <v-switch
              :input-value="trashSyncShown"
              :loading="savingTrash"
              :disabled="savingTrash"
              @change="onTrashSyncChange" />
          </v-list-item-action>
        </v-list-item>
        <v-list-item dense class="px-0 height-auto mt-6">
          <v-list-item-content class="py-0">
            <v-list-item-title>
              {{ $t('emailConnector.admin.syncSettings.junk.title') }}
            </v-list-item-title>
            <v-list-item-subtitle class="text-wrap text-light-color">
              {{ $t('emailConnector.admin.syncSettings.junk.subtitle') }}
            </v-list-item-subtitle>
          </v-list-item-content>
          <v-list-item-action class="my-0">
            <v-switch
              :input-value="junkSyncShown"
              :loading="savingJunk"
              :disabled="savingJunk"
              @change="onJunkSyncChange" />
          </v-list-item-action>
        </v-list-item>
        <v-list-item dense class="px-0 height-auto mt-6">
          <v-list-item-content class="py-0">
            <v-list-item-title>
              {{ $t('emailConnector.admin.syncSettings.draftsServer.title') }}
            </v-list-item-title>
            <v-list-item-subtitle class="text-wrap text-light-color">
              {{ $t('emailConnector.admin.syncSettings.draftsServer.subtitle') }}
            </v-list-item-subtitle>
          </v-list-item-content>
          <v-list-item-action class="my-0">
            <v-switch
              :input-value="draftsServerShown"
              :loading="savingDraftsServer"
              :disabled="savingDraftsServer"
              @change="onDraftsServerChange" />
          </v-list-item-action>
        </v-list-item>
        <v-list-item dense class="px-0 height-auto mt-6">
          <v-list-item-content class="py-0">
            <v-list-item-title>
              {{ $t('emailConnector.admin.syncSettings.customFolders.title') }}
            </v-list-item-title>
            <v-list-item-subtitle class="text-wrap text-light-color">
              {{ $t('emailConnector.admin.syncSettings.customFolders.subtitle') }}
            </v-list-item-subtitle>
          </v-list-item-content>
          <v-list-item-action class="my-0">
            <v-switch
              :input-value="customFoldersShown"
              :loading="savingCustomFolders"
              :disabled="savingCustomFolders"
              @change="onCustomFoldersChange" />
          </v-list-item-action>
        </v-list-item>
        <v-list-item dense class="px-0 height-auto mt-6">
          <v-list-item-content class="py-0">
            <v-list-item-title>
              {{ $t('emailConnector.admin.syncSettings.sharedMailboxSentCopy.title') }}
            </v-list-item-title>
            <v-list-item-subtitle class="text-wrap text-light-color">
              {{ $t('emailConnector.admin.syncSettings.sharedMailboxSentCopy.subtitle') }}
            </v-list-item-subtitle>
          </v-list-item-content>
          <v-list-item-action class="my-0">
            <v-switch
              :input-value="sharedMailboxSentCopyShown"
              @change="onSharedMailboxSentCopyChange" />
          </v-list-item-action>
        </v-list-item>
        <v-list-item dense class="px-0 height-auto mt-6">
          <v-list-item-content class="py-0">
            <v-list-item-title>
              {{ $t('emailConnector.admin.syncSettings.senderLogos.title') }}
            </v-list-item-title>
            <v-list-item-subtitle class="text-wrap text-light-color">
              {{ $t('emailConnector.admin.syncSettings.senderLogos.subtitle') }}
            </v-list-item-subtitle>
          </v-list-item-content>
          <v-list-item-action class="my-0">
            <v-switch
              :input-value="senderLogosShown"
              :loading="savingSenderLogos"
              :disabled="savingSenderLogos"
              @change="onSenderLogosChange" />
          </v-list-item-action>
        </v-list-item>
        <!-- Writing mail in a shared mailbox owner's name depends on the mail server, and is
             declared in the server's properties rather than here: one help line says so. -->
        <div class="caption text-light-color text-wrap mt-6 email-connector-send-identity-help">
          <v-icon size="14" class="me-1">fas fa-info-circle</v-icon>
          {{ $t('emailConnector.admin.syncSettings.sendIdentity.help') }}
        </div>
      </div>
      <confirm-dialog
        ref="cacheSizeConfirmDialog"
        :title="$t('emailConnector.admin.cacheSize.confirm.title')"
        :message="$t('emailConnector.admin.cacheSize.confirm.message')"
        :ok-label="$t('emailConnector.admin.syncSettings.confirm.button.confirm')"
        :cancel-label="$t('emailConnector.admin.syncSettings.confirm.button.cancel')"
        @ok="saveCacheSize"
        @dialog-closed="onCacheSizeConfirmClosed" />
      <confirm-dialog
        ref="syncPeriodConfirmDialog"
        :title="$t('emailConnector.admin.syncSettings.period.confirm.title')"
        :message="$t('emailConnector.admin.syncSettings.period.confirm.message')"
        :ok-label="$t('emailConnector.admin.syncSettings.confirm.button.confirm')"
        :cancel-label="$t('emailConnector.admin.syncSettings.confirm.button.cancel')"
        @ok="saveSyncPeriod"
        @dialog-closed="onSyncPeriodConfirmClosed" />
    </template>
  </exo-drawer>
</template>

<script>
export default {
  data() {
    return {
      drawerOpened: false,
      cacheSize: null,
      cacheSizeShown: null,
      cacheSizeOptions: [100, 250, 500, 750, 1000],
      savingCacheSize: false,
      pendingCacheSize: null,
      syncPeriod: null,
      syncPeriodShown: null,
      // Floor at 5: at 5-minute periods and 1000 connected users, that is
      // already 200 logins/minute against the shared 25-thread Quartz pool —
      // shorter is not offered.
      syncPeriodOptions: [5, 10, 15, 30, 60],
      savingSyncPeriod: false,
      pendingSyncPeriod: null,
      trashSyncEnabled: true,
      trashSyncShown: true,
      savingTrash: false,
      junkSyncEnabled: true,
      junkSyncShown: true,
      savingJunk: false,
      draftsServerEnabled: true,
      draftsServerShown: true,
      savingDraftsServer: false,
      customFoldersEnabled: true,
      customFoldersShown: true,
      savingCustomFolders: false,
      sharedMailboxSentCopyEnabled: true,
      sharedMailboxSentCopyShown: true,
      savingSharedMailboxSentCopy: false,
      queuedSharedMailboxSentCopy: null,
      senderLogosEnabled: true,
      senderLogosShown: true,
      savingSenderLogos: false,
    };
  },
  created() {
    this.$root.$on('open-email-sync-settings-drawer', this.open);
  },
  beforeDestroy() {
    this.$root.$off('open-email-sync-settings-drawer', this.open);
  },
  methods: {
    /**
     * Opens the drawer and (re)loads every setting it shows, so it never
     * displays a value stale from a previous open.
     *
     * @returns {void}
     */
    open() {
      this.drawerOpened = true;
      this.loadSettings();
      this.$refs.emailConnectorSyncSettingsDrawer.open();
    },
    /**
     * Closes the drawer. Content is only rendered while open ({@code v-if} on
     * the content slot), so nothing needs resetting here beyond that flag.
     *
     * @returns {void}
     */
    close() {
      this.drawerOpened = false;
    },
    /**
     * Fetches the six current values in parallel.
     *
     * @returns {void}
     */
    loadSettings() {
      this.$emailConnectorAdministrationService.getEmailBoxCacheSize()
        .then(size => {
          this.cacheSize = size;
          this.cacheSizeShown = size;
          if (!this.cacheSizeOptions.includes(size)) {
            this.cacheSizeOptions = [...this.cacheSizeOptions, size].sort((first, second) => first - second);
          }
        });
      this.$emailConnectorAdministrationService.getEmailBoxSyncPeriod()
        .then(period => {
          this.syncPeriod = period;
          this.syncPeriodShown = period;
          if (!this.syncPeriodOptions.includes(period)) {
            this.syncPeriodOptions = [...this.syncPeriodOptions, period].sort((first, second) => first - second);
          }
        });
      this.$emailConnectorAdministrationService.getTrashSyncEnabled()
        .then(enabled => {
          this.trashSyncEnabled = enabled;
          this.trashSyncShown = enabled;
        });
      this.$emailConnectorAdministrationService.getJunkSyncEnabled()
        .then(enabled => {
          this.junkSyncEnabled = enabled;
          this.junkSyncShown = enabled;
        });
      this.$emailConnectorAdministrationService.getServerDraftsEnabled()
        .then(enabled => {
          this.draftsServerEnabled = enabled;
          this.draftsServerShown = enabled;
        });
      this.$emailConnectorAdministrationService.getCustomFoldersEnabled()
        .then(enabled => {
          this.customFoldersEnabled = enabled;
          this.customFoldersShown = enabled;
        });
      this.$emailConnectorAdministrationService.getSharedMailboxSentCopyEnabled()
        .then(enabled => {
          this.sharedMailboxSentCopyEnabled = enabled;
          this.sharedMailboxSentCopyShown = enabled;
        });
      this.$emailConnectorAdministrationService.getSenderLogosEnabled()
        .then(enabled => {
          this.senderLogosEnabled = enabled;
          this.senderLogosShown = enabled;
        });
    },
    /**
     * Takes the focus off a list once a value is chosen, so that no focused border stays on it. The
     * input is blurred at once, the select's own blur() waiting for the next frame: a confirmation
     * opened right after would otherwise take the input as its opener and focus it again on close.
     *
     * @param {Object} select the v-select
     * @returns {void}
     */
    releaseFocus(select) {
      select?.$refs?.input?.blur();
      select?.blur?.();
    },
    /**
     * Takes the focus off a list when a value is picked in its open menu, the value it already shows
     * included: that pick raises no change. A pick made on the closed list with the keyboard keeps
     * the focus as long as it does not change the value.
     *
     * @param {Object} select the v-select
     * @returns {void}
     */
    releaseFocusOfOpenList(select) {
      if (select?.isMenuActive) {
        this.releaseFocus(select);
      }
    },
    /**
     * Opens the confirmation before applying a cache size change — every
     * mailbox re-syncs fully once this saves.
     *
     * @param {Number} value the newly selected cache size
     * @returns {void}
     */
    confirmCacheSizeChange(value) {
      this.releaseFocus(this.$refs.cacheSizeSelect);
      this.cacheSizeShown = value;
      this.pendingCacheSize = value;
      this.$refs.cacheSizeConfirmDialog.open();
    },
    /**
     * Applies the confirmed cache size.
     *
     * @returns {void}
     */
    saveCacheSize() {
      const value = this.pendingCacheSize;
      this.pendingCacheSize = null;
      this.savingCacheSize = true;
      this.$emailConnectorAdministrationService.updateEmailBoxCacheSize(value)
        .then(() => {
          this.cacheSize = value;
          this.cacheSizeShown = value;
          this.$root.$emit('alert-message', this.$t('emailConnector.admin.cacheSize.success'), 'success');
        })
        .catch(() => {
          this.cacheSizeShown = this.cacheSize;
          this.$root.$emit('alert-message', this.$t('emailConnector.admin.cacheSize.error'), 'error');
        })
        .finally(() => this.savingCacheSize = false);
    },
    /**
     * Shows the stored value again when the confirmation closes without having been confirmed: the
     * pending value is still there then, a confirmation taking it first.
     *
     * @returns {void}
     */
    onCacheSizeConfirmClosed() {
      if (this.pendingCacheSize !== null) {
        this.cacheSizeShown = this.cacheSize;
        this.pendingCacheSize = null;
      }
    },
    /**
     * Opens the confirmation before applying a sync period change — the
     * dispatcher applies it to every active mailbox at its next tick, and
     * raises the inactive period to match when this one overtakes it (the
     * tiering rows re-read it: they watch the value passed to them).
     *
     * @param {Number} value the newly selected period, in minutes
     * @returns {void}
     */
    confirmSyncPeriodChange(value) {
      this.releaseFocus(this.$refs.syncPeriodSelect);
      this.syncPeriodShown = value;
      this.pendingSyncPeriod = value;
      this.$refs.syncPeriodConfirmDialog.open();
    },
    /**
     * Applies the confirmed sync period.
     *
     * @returns {void}
     */
    saveSyncPeriod() {
      const value = this.pendingSyncPeriod;
      this.pendingSyncPeriod = null;
      this.savingSyncPeriod = true;
      this.$emailConnectorAdministrationService.updateEmailBoxSyncPeriod(value)
        .then(() => {
          this.syncPeriod = value;
          this.syncPeriodShown = value;
          this.$root.$emit('alert-message', this.$t('emailConnector.admin.syncSettings.period.success'), 'success');
        })
        .catch(() => {
          this.syncPeriodShown = this.syncPeriod;
          this.$root.$emit('alert-message', this.$t('emailConnector.admin.syncSettings.period.error'), 'error');
        })
        .finally(() => this.savingSyncPeriod = false);
    },
    /**
     * Shows the stored value again when the confirmation closes without having been confirmed: the
     * pending value is still there then, a confirmation taking it first.
     *
     * @returns {void}
     */
    onSyncPeriodConfirmClosed() {
      if (this.pendingSyncPeriod !== null) {
        this.syncPeriodShown = this.syncPeriod;
        this.pendingSyncPeriod = null;
      }
    },
    /**
     * Saves the Trash sync switch on change — no confirmation, it only
     * withdraws a read (see the row's subtitle).
     *
     * @param {Boolean} enabled the new switch value
     * @returns {void}
     */
    onTrashSyncChange(enabled) {
      this.trashSyncShown = enabled;
      this.savingTrash = true;
      this.$emailConnectorAdministrationService.updateTrashSyncEnabled(enabled)
        .then(() => this.trashSyncEnabled = enabled)
        .catch(() => {
          this.trashSyncShown = this.trashSyncEnabled;
          this.$root.$emit('alert-message', this.$t('emailConnector.admin.syncSettings.error'), 'error');
        })
        .finally(() => this.savingTrash = false);
    },
    /**
     * Saves the Junk sync switch on change.
     *
     * @param {Boolean} enabled the new switch value
     * @returns {void}
     */
    onJunkSyncChange(enabled) {
      this.junkSyncShown = enabled;
      this.savingJunk = true;
      this.$emailConnectorAdministrationService.updateJunkSyncEnabled(enabled)
        .then(() => this.junkSyncEnabled = enabled)
        .catch(() => {
          this.junkSyncShown = this.junkSyncEnabled;
          this.$root.$emit('alert-message', this.$t('emailConnector.admin.syncSettings.error'), 'error');
        })
        .finally(() => this.savingJunk = false);
    },
    /**
     * Saves the server-side drafts switch on change.
     *
     * @param {Boolean} enabled the new switch value
     * @returns {void}
     */
    onDraftsServerChange(enabled) {
      this.draftsServerShown = enabled;
      this.savingDraftsServer = true;
      this.$emailConnectorAdministrationService.updateServerDraftsEnabled(enabled)
        .then(() => this.draftsServerEnabled = enabled)
        .catch(() => {
          this.draftsServerShown = this.draftsServerEnabled;
          this.$root.$emit('alert-message', this.$t('emailConnector.admin.syncSettings.error'), 'error');
        })
        .finally(() => this.savingDraftsServer = false);
    },
    /**
     * Saves the custom-folders master switch on change. Unlike the other
     * three switches, this one withdraws the whole feature at once (see the
     * row's subtitle) — but nothing is deleted, so it still saves on change
     * rather than behind a confirmation: there is no data loss to warn about,
     * only a visibility change that reverses cleanly.
     *
     * @param {Boolean} enabled the new switch value
     * @returns {void}
     */
    onCustomFoldersChange(enabled) {
      this.customFoldersShown = enabled;
      this.savingCustomFolders = true;
      this.$emailConnectorAdministrationService.updateCustomFoldersEnabled(enabled)
        .then(() => this.customFoldersEnabled = enabled)
        .catch(() => {
          this.customFoldersShown = this.customFoldersEnabled;
          this.$root.$emit('alert-message', this.$t('emailConnector.admin.syncSettings.error'), 'error');
        })
        .finally(() => this.savingCustomFolders = false);
    },
    /**
     * Saves the switch of the copy into a shared mailbox owner's Sent folder on change
     * (EXO-90551). Nothing already filed is touched either way, so it saves on change,
     * like the custom-folders switch. The switch shows the value chosen last, at once and
     * with no pending state, while the stored value is kept apart: a change made while a
     * save runs is kept and saved after it, so the last value chosen is the one stored.
     * A refused save with no later change shows the stored value again, through the
     * input-value prop: the switch keeps the value it was flipped to until that prop
     * changes.
     *
     * @param {Boolean} enabled the new switch value
     * @returns {void}
     */
    onSharedMailboxSentCopyChange(enabled) {
      this.sharedMailboxSentCopyShown = enabled;
      if (this.savingSharedMailboxSentCopy) {
        this.queuedSharedMailboxSentCopy = enabled;
        return;
      }
      this.savingSharedMailboxSentCopy = true;
      this.$emailConnectorAdministrationService.updateSharedMailboxSentCopyEnabled(enabled)
        .then(() => this.sharedMailboxSentCopyEnabled = enabled)
        .catch(() => {
          if (this.queuedSharedMailboxSentCopy === null) {
            this.sharedMailboxSentCopyShown = this.sharedMailboxSentCopyEnabled;
          }
          this.$root.$emit('alert-message', this.$t('emailConnector.admin.syncSettings.error'), 'error');
        })
        .finally(() => {
          this.savingSharedMailboxSentCopy = false;
          const queued = this.queuedSharedMailboxSentCopy;
          this.queuedSharedMailboxSentCopy = null;
          if (queued !== null && queued !== this.sharedMailboxSentCopyEnabled) {
            this.onSharedMailboxSentCopyChange(queued);
          }
        });
    },
    /**
     * Saves the switch of the senders' brand logos on change (EXO-90893). Off, the
     * server fetches nothing more and senders keep their initials.
     *
     * @param {Boolean} enabled the new switch value
     * @returns {void}
     */
    onSenderLogosChange(enabled) {
      this.senderLogosShown = enabled;
      this.savingSenderLogos = true;
      this.$emailConnectorAdministrationService.updateSenderLogosEnabled(enabled)
        .then(() => this.senderLogosEnabled = enabled)
        .catch(() => {
          this.senderLogosShown = this.senderLogosEnabled;
          this.$root.$emit('alert-message', this.$t('emailConnector.admin.syncSettings.error'), 'error');
        })
        .finally(() => this.savingSenderLogos = false);
    },
  },
};
</script>

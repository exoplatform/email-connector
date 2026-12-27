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

<template>
  <v-app
    role="main"
    id="emailConnectorMailBox">
    <email-connector-user-setting-connectors-drawer />
    <email-connector-user-setting-drawer :user-email-setting="userEmailSetting" />
    <!-- The settings' own folders drawer and its name drawer, reused whole, opened from
         the full-screen folder column (EXO-90415). Like the two drawers above, they are
         registered by the user-setting bundle, which every opening of this app requires
         first (see extensions.js), and speak to this app through its root. -->
    <email-connector-user-setting-folders-drawer />
    <email-connector-user-setting-folder-name-drawer />
    <email-connector-mail-box-drawer />
    <email-connector-mail-box-drawer-list-item-detail />
    <email-connector-new-email-drawer />
    <email-connector-new-email-drawer-no-subject-confirm-popup />
    <!-- Mounted at the app root, not inside the mailbox drawer: the permanent delete is
         asked from the row menu, from the reader and from the bulk toolbar, and the
         reader lives outside that drawer. One dialog, one wording, whoever asks. -->
    <email-connector-mail-box-purge-confirm-popup />
    <!-- Mounted beside it, for the same reason: Discard is asked from the Drafts
         listing's row menu and from its bulk toolbar, and both must ask it in the same
         words. The two places that discard a draft WITHOUT asking are deliberate and
         are not these: the composer's own Discard button, which is itself the explicit
         act, and the draft strip inside a conversation (EmailConnectorMailBoxDrawer-
         ThreadContent), which predates this dialog. -->
    <email-connector-mail-box-discard-drafts-confirm-popup />
    <!-- Taking mail out of a mailbox somebody shared with the user, asked once per
         session per mailbox (delegation plan 7.6), from wherever it was asked. -->
    <email-connector-shared-mailbox-confirm-popup />
    <!-- The settings' "Mailbox sharing" drawer, reused whole, opened on its "Shared with
         me" tab by the mailbox switcher's "Manage shared mailboxes" (plan 7.3), with the
         invite drawer its other tab's Share button opens and the "Folders and access"
         drawer its rows open (EXO-90556); all registered by the user-setting bundle,
         like the folders drawers above. -->
    <email-connector-user-setting-mailbox-sharing-drawer />
    <email-connector-user-setting-sharing-invite-drawer />
    <email-connector-user-setting-folder-access-drawer />
    <!-- The settings' automatic reply drawer, reused whole, opened by the mailbox band's
         Edit (EXO-90642); registered by the user-setting bundle, like the drawers above. -->
    <email-connector-user-setting-absence-drawer />
    <!-- The settings' forwarding drawer, reused whole, opened by the mailbox band's
         Manage (EXO-90656); registered by the user-setting bundle. -->
    <email-connector-user-setting-forwarding-drawer />
    <!-- The settings' filters drawer, reused whole, opened by a mail's "Create a filter
         from this mail" with the rule the mail suggests (EXO-90654), and on its list by
         the AI assistant's automation form (EXO-98146); registered by the user-setting
         bundle, like the drawers above. -->
    <email-connector-user-setting-filters-drawer />
    <!-- A filter's matched mails, stacked over the filters drawer; mounted after it. -->
    <email-connector-user-setting-filter-log-drawer />
    <email-connector-mail-box-move-to-folder-drawer />
    <email-connector-mail-box-source-drawer />
    <!-- The mailbox's advanced search (EXO-90838), opened from the list's chips row and
         from the search's own chips. -->
    <email-connector-mail-box-advanced-search-drawer />
    <!-- "Import mail..." (EXO-90846), opened from the actions menu and by files dropped on
         a folder of the full-screen column. -->
    <email-connector-mail-box-import-drawer />
    <email-connector-mail-box-drawer-attachments-drawer />
    <email-connector-mail-box-drawer-list-item-action-menu-drawer />
    <!-- A user managed mode governs and who has no connection yet is offered the
         designated mailbox, in one click, instead of the connectors drawer (EXO-90836). -->
    <exo-confirm-dialog
      ref="managedConnectDialog"
      :title="$t('UserSettings.emailConnector.managed.dialog.title')"
      :message="$t('UserSettings.emailConnector.managed.description')"
      :ok-label="$t('UserSettings.emailConnector.managed.connect')"
      :cancel-label="$t('UserSettings.emailConnector.managed.dialog.cancel')"
      @ok="connectManaged" />
  </v-app>
</template>

<script>
import { OPEN_FILTERS_DRAWER_EVENT } from '../../email-connector-user-setting/js/EmailConnectorFilters.js';
import { OPEN_FORWARDING_DRAWER_EVENT } from '../../email-connector-user-setting/js/EmailConnectorForwarding.js';

export default {
  data() {
    return {
      // What a managed user's one-click connection resumes once it is recorded: the
      // opening that found no connection.
      afterManagedConnect: null,
      userEmailSetting: {
        emailConnectorId: '',
        emailConnectorImageUrl: '',
        emailConnectorIcon: '',
        emailAddress: '',
        emailPassword: ''
      }
    };
  },
  mounted() {
    document.addEventListener('quick-action-mailBox-drawer', this.openDrawer);
    document.addEventListener('open-email-compose-with-attachment', this.openComposeWithAttachment);
    document.addEventListener('open-email-composer', this.openComposer);
  },
  beforeDestroy() {
    document.removeEventListener('quick-action-mailBox-drawer', this.openDrawer);
    document.removeEventListener('open-email-compose-with-attachment', this.openComposeWithAttachment);
    document.removeEventListener('open-email-composer', this.openComposer);
  },
  methods: {
    openDrawer(event) {
      this.$emailConnectorCommonService.getUserEmailSetting().then(userEmailSetting => {
        this.userEmailSetting = userEmailSetting;
        if (this.userEmailSetting.connected && event?.detail?.forwarding) {
          // The forwarding drawer alone, as the band's Manage opens it: a forwarding
          // notification's click (EXO-90656).
          this.$root.$emit(OPEN_FORWARDING_DRAWER_EVENT);
        } else if (this.userEmailSetting.connected && event?.detail?.filters) {
          // The filters drawer alone, on its list, as the Settings row opens it: the
          // mail icon of the AI assistant's automation form (EXO-98146); or showing the
          // filter the assistant created (EXO-98420).
          this.$root.$emit(OPEN_FILTERS_DRAWER_EVENT, { highlight: event.detail.highlight });
        } else if (this.userEmailSetting.connected && event?.detail?.sharedWithMe) {
          // The sharing drawer alone, on "Shared with me", as the switcher's "Manage
          // shared mailboxes" opens it: a shared-mailbox invitation's click (EXO-90830).
          this.$root.$emit('open-email-shared-with-me-drawer');
        } else if (this.userEmailSetting.connected) {
          this.$root.$emit('open-mail-box-drawer', event?.detail);
        }
        else {
          this.offerConnection(() => this.openDrawer(event));
        }
      });
    },
    /**
     * What an opening that finds no connection offers: the connectors drawer, or, to a
     * user managed mode governs, the designated mailbox in one click (EXO-90836) - or
     * why not, when the organization's server refused their account (EXO-91017).
     *
     * @param {Function} resume the opening to run again once a managed connection is
     *          recorded
     * @returns {void}
     */
    offerConnection(resume) {
      if (this.userEmailSetting.managed && this.userEmailSetting.refused) {
        // The organization's server refused the user's account (EXO-91017): nothing to
        // connect in one click, only the reason.
        this.$root.$emit('alert-message', this.$t('UserSettings.emailConnector.managed.refused'), 'warning');
      } else if (this.userEmailSetting.managed) {
        this.afterManagedConnect = resume;
        this.$refs.managedConnectDialog.open();
      } else {
        this.$root.$emit('open-user-setting-connectors-drawer');
      }
    },
    connectManaged() {
      const resume = this.afterManagedConnect;
      this.afterManagedConnect = null;
      this.$emailConnectorCommonService.connectThroughProvider(this.userEmailSetting.managedConnectorId)
        .then(() => {
          document.dispatchEvent(new CustomEvent('refresh-user-email-setting'));
          if (resume) {
            resume();
          }
        })
        .catch(error => this.$emailConnectorCommonService.getUserEmailSetting()
          .catch(() => null)
          .then(userEmailSetting => {
            if (userEmailSetting) {
              this.userEmailSetting = userEmailSetting;
            }
            // A refusal of the user's own account was recorded by this click: its
            // message, rather than "try again later".
            if (userEmailSetting?.managed && userEmailSetting?.refused) {
              this.$root.$emit('alert-message', this.$t('UserSettings.emailConnector.managed.refused'), 'warning');
            } else {
              this.$root.$emit('alert-message', this.$t(error?.code || 'UserSettings.emailConnector.managed.connect.error'), 'error');
            }
          }));
    },
    // Entry point used by other apps (e.g. the Documents "Send by email" action) to
    // open a NEW email pre-seeded with a document as an attachment. Same connected
    // gate as openDrawer; once the compose drawer is open its attachments component
    // becomes active, so we seed via the existing 'attachment-added' DOM event (the
    // very path the CKEditor picker uses) on the next tick.
    openComposeWithAttachment(event) {
      const attachment = event?.detail?.attachment;
      this.$emailConnectorCommonService.getUserEmailSetting().then(userEmailSetting => {
        this.userEmailSetting = userEmailSetting;
        if (!this.userEmailSetting.connected) {
          this.offerConnection(() => this.openComposeWithAttachment(event));
          return;
        }
        this.$root.$emit('open-new-email-drawer');
        if (attachment) {
          this.$nextTick(() => setTimeout(() => document.dispatchEvent(new CustomEvent('attachment-added', {
            detail: { attachment },
          })), 400));
        }
      });
    },
    // Entry point used by other apps (the Contacts drawer's "compose to") to open
    // a NEW email with the recipients prefilled. Same connected gate as the other
    // entry points; the prefill travels as the composer open event's 4th argument
    // so reply/forward stay untouched.
    openComposer(event) {
      const prefill = event?.detail;
      this.$emailConnectorCommonService.getUserEmailSetting().then(userEmailSetting => {
        this.userEmailSetting = userEmailSetting;
        if (!this.userEmailSetting.connected) {
          this.offerConnection(() => this.openComposer(event));
          return;
        }
        this.$root.$emit('open-new-email-drawer', null, false, false, prefill);
      });
    },
  }
};
</script>
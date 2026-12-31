/*
 * Copyright (C) 2025 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

// The actions of a received attachment are themselves extensions, so that another
// add-on contributes one without this app knowing about it. Registered here rather
// than by the menu component: they exist as soon as the app is loaded, and other
// add-ons can look the point up before any mail is opened.
import './js/EmailConnectorAttachmentActions.js';
import './initComponents.js';
import * as emailConnectorMailBoxService from './js/EmailConnectorMailBoxService.js';

if (!Vue.prototype.$emailConnectorMailBoxService) {
  window.Object.defineProperty(Vue.prototype, '$emailConnectorMailBoxService', {
    value: emailConnectorMailBoxService,
  });
}
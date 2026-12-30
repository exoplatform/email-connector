/*
 * Copyright (C) 2026 eXo Platform SAS.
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

/*
 * The mailbox app, the contacts app and the chat's contact drawers are not on the
 * page: each is loaded the first time it is asked for, through this function, which
 * shows the top loading bar while it loads and says so when it cannot.
 */

// The quick actions' labels, through this web application's own address. The
// platform does not ask again, until the page is reloaded, for an address it failed
// to read: the launcher's is not the one asked here.
const MESSAGES_URL = '/email-connector/i18n/locale.portlet.QuickActions';

const OPEN_ERROR_KEY = 'emailConnector.application.openError';

// The latest opening asked for: the next one waits for it. Each bundle that includes
// this file opens one application, and holds its own.
let lastOpening = Promise.resolve();

/**
 * Loads an application's modules, then has the caller open it. Each call asks for its
 * modules at once, so that a module load that never answers holds no later call. The
 * openings run one after the other: one asked while the application loads reaches it
 * once it is there, and one that waits on what it reads itself, its translations or a
 * file, holds the next ones until that answers. One that fails shows an error and
 * leaves the next to load again.
 *
 * @param {Array} modules the names of the application's modules
 * @param {Function} onLoaded called with the platform i18n loader, then the loaded
 *        modules; returns a promise resolved once what it opens is on the page
 * @returns {void}
 */
export function loadApplication(modules, onLoaded) {
  const firstLoad = !modules.every(module => window.require.defined(module));
  if (firstLoad) {
    document.dispatchEvent(new CustomEvent('displayTopBarLoading'));
  }
  requireModules(modules)
    .then(loaded => {
      lastOpening = lastOpening.catch(() => null).then(() => onLoaded(...loaded));
      return lastOpening;
    })
    .catch(error => {
      console.error('The application could not be opened', error);
      showOpenError();
    })
    .finally(() => firstLoad && document.dispatchEvent(new CustomEvent('hideTopBarLoading')));
}

/**
 * One load of an application's modules. What could not be loaded is forgotten, so
 * that RequireJS asks for it again: by the next opening, along with its modules, or
 * by whoever requires it. RequireJS calls the callback of a failed call once a
 * later one succeeds, which the settled promise ignores.
 *
 * @param {Array} modules the names of the application's modules
 * @returns {Promise<Array>} the platform i18n loader, then the loaded modules, then
 *        those asked again
 */
function requireModules(modules) {
  forgetFailedModules();
  const forgotten = forgottenUnder(modules);
  return new Promise((resolve, reject) => window.require(
    ['SHARED/eXoVueI18n', ...modules, ...forgotten],
    (...loaded) => resolve(loaded),
    error => {
      forgetFailedModules();
      reject(error);
    }));
}

/**
 * RequireJS asks again for a file it could not load only once its module is
 * forgotten, and never answers who requires a module still holding its error. It
 * tells a module that one of its libraries failed once, never of a second one, so
 * what failed is read from its registry. A module that only waits is left there.
 *
 * @returns {void}
 */
function forgetFailedModules() {
  const { registry } = window.require.s.contexts._;
  Object.keys(registry)
    .filter(module => registry[module].error)
    .forEach(module => window.require.undef(module));
}

/**
 * What the modules wait for, at any depth, that nobody loads any more: a module
 * already waiting does not ask again for a dependency that was forgotten.
 *
 * @param {Array} modules the names of the application's modules
 * @returns {Array} the names of those dependencies, neither loaded nor loading
 */
function forgottenUnder(modules) {
  const { registry } = window.require.s.contexts._;
  const visited = new Set();
  const forgottenFrom = name => {
    if (visited.has(name)) {
      return [];
    }
    visited.add(name);
    if (registry[name]) {
      return registry[name].depMaps.flatMap(dependency => forgottenFrom(dependency.id));
    }
    return modules.includes(name) || window.require.defined(name) ? [] : [name];
  };
  return modules.flatMap(forgottenFrom);
}

/**
 * The platform's alert, saying the application could not be opened. Without its
 * label, when even that one cannot be read, the console's error stands alone.
 *
 * @returns {void}
 */
function showOpenError() {
  const lang = eXo.env.portal.language;
  window.require(['SHARED/eXoVueI18n'], exoi18n => Promise.resolve(exoi18n.i18n.te(OPEN_ERROR_KEY)
    ? exoi18n.i18n
    : exoi18n.loadLanguageAsync(lang, `${MESSAGES_URL}?lang=${lang}`))
    .then(i18n => {
      if (i18n.te(OPEN_ERROR_KEY)) {
        document.dispatchEvent(new CustomEvent('alert-message', {
          detail: {
            alertType: 'error',
            alertMessage: i18n.t(OPEN_ERROR_KEY),
          },
        }));
      }
    })
    .catch(error => console.error('The error message could not be loaded', error)));
}

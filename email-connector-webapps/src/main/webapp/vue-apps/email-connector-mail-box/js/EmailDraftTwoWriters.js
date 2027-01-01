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

/**
 * The document event a page receives when one of its user's drafts was written
 * (EXO-98514): SenderLogoWebSocketService.DRAFT_CHANGED_EVENT, detail.message.draftLocalId
 * and detail.message.draftRevision.
 */
export const DRAFT_CHANGED_EVENT = 'emailConnector.draft.changed';

/** The refusal of a send or a schedule made from an older text than the stored one. */
export const DRAFT_CHANGED_ELSEWHERE = 'emailConnector.drafts.changedElsewhere';

/** What the composer does of a save the server did not write. */
export const DROPPED_SAVE = {
  /** The stored text is this composer's own: only the revision moved. */
  ADOPT: 'ADOPT',
  /** Nothing of the user's is at stake: the stored text is shown. */
  SHOW: 'SHOW',
  /** The user wrote something else: they are asked which text to keep. */
  ASK: 'ASK',
  /** They are being asked already: the other text is the newer one now. */
  REFRESH: 'REFRESH',
  /** The composer closed on a text that is stored nowhere: it becomes a draft of its own. */
  KEEP_AS_NEW: 'KEEP_AS_NEW',
  /** The composer closed: its closing save, still to come, settles it. */
  LEAVE: 'LEAVE',
};

/**
 * The addresses of a recipient field, for comparison.
 *
 * @param {Array} recipients - the recipients, may be null
 * @returns {Array} their addresses, in order
 */
function addressesOf(recipients) {
  return (recipients || []).map(recipient => recipient?.address?.trim()?.toLowerCase()).filter(address => address);
}

/**
 * What a draft says, as one string: its text, its recipients and the choices saved with
 * them -- not its files, nor its revision. Two states of a draft with the same one say the
 * same thing, whoever wrote them.
 *
 * @param {object} draft - a draft as the server answers it, or as a save sends it
 * @returns {string} the string, or null for no draft
 */
export function draftFingerprint(draft) {
  if (!draft) {
    return null;
  }
  return JSON.stringify([
    draft.subject || '',
    draft.content?.body || '',
    addressesOf(draft.to),
    addressesOf(draft.cc),
    addressesOf(draft.bcc),
    !!draft.readReceiptRequested,
    draft.sendMode || 'NONE',
  ]);
}

/**
 * What to do of a save the server did not write, the draft having changed since the text it
 * was made from was read (EXO-98514).
 *
 * @param {object} state - what is known of the save and of the composer
 * @param {boolean} state.ownText - whether the stored text is one this composer wrote
 * @param {boolean} state.untouched - whether the user wrote nothing since the last text
 *          this composer read or stored
 * @param {boolean} state.asking - whether the user is being asked which text to keep
 * @param {boolean} state.closed - whether the composer closed on this draft
 * @param {boolean} state.closing - whether the save is the one the close fired
 * @returns {string} one of {@link DROPPED_SAVE}
 */
export function droppedSaveOutcome({ownText, untouched, asking, closed, closing}) {
  if (closed && !closing) {
    return DROPPED_SAVE.LEAVE;
  }
  if (asking) {
    return DROPPED_SAVE.REFRESH;
  }
  if (ownText) {
    return DROPPED_SAVE.ADOPT;
  }
  if (closing) {
    return untouched ? DROPPED_SAVE.LEAVE : DROPPED_SAVE.KEEP_AS_NEW;
  }
  return untouched ? DROPPED_SAVE.SHOW : DROPPED_SAVE.ASK;
}

/**
 * A local id for a draft this page creates: a random UUID. Not crypto.randomUUID, which a
 * browser only has over https.
 *
 * @returns {string} the id
 */
export function newDraftLocalId() {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = bytes[6] & 0x0f | 0x40;
  bytes[8] = bytes[8] & 0x3f | 0x80;
  const hex = [...bytes].map(byte => byte.toString(16).padStart(2, '0')).join('');
  return hex.replace(/^(.{8})(.{4})(.{4})(.{4})/, '$1-$2-$3-$4-');
}

/**
 * A body without the pictures stored on a draft: pointing at a file its own draft does not
 * have, a picture reaches the recipient as a link they cannot open.
 *
 * @param {string} body - the body
 * @returns {string} the body without them
 */
export function withoutDraftPictures(body) {
  return withKeptPictures(body, {});
}

/**
 * A body whose pictures point at their copies on the draft it is kept in. Those of that
 * draft already are left alone; those that were not copied are taken off.
 *
 * @param {string} body - the body
 * @param {object} kept - {draftLocalId, copies}: the draft, and the id of each copy by the
 *          id of the file it was made from
 * @returns {string} the body to show or store
 */
export function withKeptPictures(body, {draftLocalId, copies = {}}) {
  const address = /\/email-box\/drafts\/([^/"']+)\/attachments\/(\d+)/g;
  return (body || '').replace(/<img\b[^<>]*>/gi, image => {
    const [, draft, id] = new RegExp(address.source).exec(image) || [];
    return !id || draft === draftLocalId || copies[id] ? image : '';
  }).replace(address, (whole, draft, id) => (draft === draftLocalId || !copies[id] ? whole
    : `/email-box/drafts/${draftLocalId}/attachments/${copies[id]}`));
}

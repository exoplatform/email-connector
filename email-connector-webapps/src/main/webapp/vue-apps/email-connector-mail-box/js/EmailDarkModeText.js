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

// EXO-97826 — in the dark version, a received mail is shown on the reader's dark
// background, and the frame's theme makes the text the sender left uncoloured light.
// Many clients (Outlook first) colour every line themselves, black or "windowtext",
// and that text stayed black on the dark background. Here, once the mail is loaded,
// each piece of text is compared with the background it really sits on: when the two
// are too close to read, the text gets a light colour; when they read well already
// (the sender's own white table, a light text), nothing changes.

/** The contrast, as WCAG measures it, under which a text is taken as unreadable. */
export const MIN_CONTRAST = 4.5;

/** The background assumed when the reader's own cannot be read. */
export const DEFAULT_DARK_BACKGROUND = { r: 30, g: 30, b: 30 };

/**
 * Below this background luminance a light text reads better than a dark one: black and
 * white have the same WCAG contrast on a luminance of about 0.179.
 */
const LIGHT_TEXT_BELOW = 0.179;

/** The text colour of the light version, where the frame leaves uncoloured text black. */
const LIGHT_VERSION_TEXT = 'rgb(0, 0, 0)';

/** The link colour of the light version: the reader's base style uses it too. */
export const LIGHT_VERSION_LINK = 'rgb(26, 115, 232)';

/** The dark theme's text colour in the frame: its style and the adjustment both use it. */
export const THEME_TEXT_COLOR = 'var(--allPagesBaseTextColor, #E6E9EB)';

/** The dark theme's link colour in the frame: its style and the adjustment both use it. */
export const THEME_LINK_COLOR = 'var(--allPagesPrimaryTextColor, #1a73e8)';

/** Below this saturation a colour is a grey, and the theme's text colour replaces it. */
const GREY_SATURATION = 0.15;

/** Elements whose text is not shown: a style sheet the sender left in the body. */
const NO_TEXT_TAGS = ['style', 'script', 'template', 'title'];

/** The attribute that marks an element whose colour this module changed. */
export const ADAPTED_ATTRIBUTE = 'data-ec-dark-text';

/**
 * Read a computed colour, as getComputedStyle gives it.
 *
 * @param {string} value a colour such as `rgb(0, 0, 0)` or `rgba(0, 0, 0, 0.5)`
 * @returns {{r: number, g: number, b: number, a: number}|null} its channels, or null
 *          when it is written in any other form
 */
export function parseColor(value) {
  const match = /^rgba?\(\s*([\d.]+)[\s,]+([\d.]+)[\s,]+([\d.]+)(?:\s*[,/]\s*([\d.]+%?))?\s*\)$/i.exec((value || '').trim());
  if (!match) {
    return null;
  }
  let alpha = 1;
  if (match[4]) {
    alpha = match[4].endsWith('%') ? parseFloat(match[4]) / 100 : parseFloat(match[4]);
  }
  return { r: +match[1], g: +match[2], b: +match[3], a: alpha };
}

/**
 * The relative luminance of a colour, as WCAG defines it.
 *
 * @param {{r: number, g: number, b: number}} color the colour
 * @returns {number} from 0 (black) to 1 (white)
 */
export function luminance({ r, g, b }) {
  const [lr, lg, lb] = [r, g, b].map(channel => {
    const c = channel / 255;
    return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  });
  return 0.2126 * lr + 0.7152 * lg + 0.0722 * lb;
}

/**
 * The contrast ratio of two colours, as WCAG defines it.
 *
 * @param {{r: number, g: number, b: number}} first a colour
 * @param {{r: number, g: number, b: number}} second the other colour
 * @returns {number} from 1 (the same luminance) to 21 (black on white)
 */
export function contrast(first, second) {
  const [light, dark] = [luminance(first), luminance(second)].sort((x, y) => y - x);
  return (light + 0.05) / (dark + 0.05);
}

/**
 * Lay a colour that may be translucent over the one beneath it.
 *
 * @param {{r: number, g: number, b: number, a: number}} top the translucent colour
 * @param {{r: number, g: number, b: number}} below the opaque colour beneath
 * @returns {{r: number, g: number, b: number}} the opaque colour seen
 */
function blend(top, below) {
  const a = typeof top.a === 'number' ? top.a : 1;
  return {
    r: Math.round(top.r * a + below.r * (1 - a)),
    g: Math.round(top.g * a + below.g * (1 - a)),
    b: Math.round(top.b * a + below.b * (1 - a)),
  };
}

function toHsl({ r, g, b }) {
  const [rr, gg, bb] = [r / 255, g / 255, b / 255];
  const max = Math.max(rr, gg, bb);
  const min = Math.min(rr, gg, bb);
  const l = (max + min) / 2;
  if (max === min) {
    return { h: 0, s: 0, l };
  }
  const d = max - min;
  const s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
  let h;
  if (max === rr) {
    h = (gg - bb) / d + (gg < bb ? 6 : 0);
  } else if (max === gg) {
    h = (bb - rr) / d + 2;
  } else {
    h = (rr - gg) / d + 4;
  }
  return { h: h / 6, s, l };
}

function toRgb({ h, s, l }) {
  if (s === 0) {
    const v = Math.round(l * 255);
    return { r: v, g: v, b: v };
  }
  const hue = (p, q, t) => {
    let tt = t;
    if (tt < 0) {
      tt += 1;
    }
    if (tt > 1) {
      tt -= 1;
    }
    if (tt < 1 / 6) {
      return p + (q - p) * 6 * tt;
    }
    if (tt < 1 / 2) {
      return q;
    }
    if (tt < 2 / 3) {
      return p + (q - p) * (2 / 3 - tt) * 6;
    }
    return p;
  };
  const q = l < 0.5 ? l * (1 + s) : l + s - l * s;
  const p = 2 * l - q;
  return {
    r: Math.round(hue(p, q, h + 1 / 3) * 255),
    g: Math.round(hue(p, q, h) * 255),
    b: Math.round(hue(p, q, h - 1 / 3) * 255),
  };
}

/**
 * The light colour that replaces a coloured text too dark for its background: the same
 * hue, its lightness mirrored, then raised until it reads on the background. A dark
 * blue becomes a light blue, a dark red a light red, so the sender's emphasis survives.
 *
 * @param {{r: number, g: number, b: number}} color the sender's colour
 * @param {{r: number, g: number, b: number}} background the background it sits on
 * @returns {string} the colour to write, as `rgb(...)`
 */
export function lightenedColor(color, background) {
  const hsl = toHsl(color);
  let l = Math.max(1 - hsl.l, 0.6);
  let candidate = toRgb({ ...hsl, l });
  while (contrast(candidate, background) < MIN_CONTRAST && l < 0.95) {
    l = Math.min(l + 0.05, 0.95);
    candidate = toRgb({ ...hsl, l });
  }
  return `rgb(${candidate.r}, ${candidate.g}, ${candidate.b})`;
}

/**
 * Whether an element holds text of its own, outside its child elements.
 *
 * @param {Element} element the element
 * @returns {boolean} true when one of its own text nodes is not blank
 */
function hasOwnText(element) {
  return Array.from(element.childNodes).some(node => node.nodeType === 3 && node.nodeValue.trim() !== '');
}

/**
 * The opaque colour behind an element: the background of the element or of its nearest
 * ancestor that paints one, translucent ones laid over what is beneath them, and the
 * reader's own background when none of them paints any.
 *
 * @param {Element} element the element
 * @param {Window} view the frame's window
 * @param {{r: number, g: number, b: number}} readerBackground the reader's background
 * @returns {{r: number, g: number, b: number}|null} the colour seen behind the text,
 *          or null when a picture is part of it, which no colour can stand for
 */
export function backgroundBehind(element, view, readerBackground) {
  const layers = [];
  for (let current = element; current && current.nodeType === 1; current = current.parentElement) {
    const style = view.getComputedStyle(current);
    if (style.backgroundImage && style.backgroundImage !== 'none') {
      return null;
    }
    const color = parseColor(style.backgroundColor);
    if (color && color.a > 0) {
      layers.push(color);
      if (color.a >= 1) {
        break;
      }
    }
  }
  let seen = readerBackground;
  for (let i = layers.length - 1; i >= 0; i--) {
    seen = blend(layers[i], seen);
  }
  return seen;
}

/**
 * Resolve a CSS colour in the frame, out of the reach of the sender's style sheets: an
 * important inline colour on a probe that no sender selector targets by its tag.
 *
 * @param {Document} doc the frame's document
 * @param {string} cssColor the colour, such as `var(--allPagesBaseTextColor, #E6E9EB)`
 * @returns {string} its computed value, as getComputedStyle gives it
 */
function resolvedColor(doc, cssColor) {
  const probe = doc.createElement('span');
  probe.style.setProperty('display', 'none', 'important');
  probe.style.setProperty('color', cssColor, 'important');
  doc.body.appendChild(probe);
  const color = doc.defaultView.getComputedStyle(probe).color;
  probe.remove();
  return color;
}

/**
 * The colour that replaces a text unreadable on its background, or null when no
 * replacement reads better than the sender's colour.
 * <p>
 * On a dark background, a too dark text becomes light: a grey one takes the theme's
 * text colour, a coloured one keeps its hue. On a light background the sender painted,
 * only the colours the dark theme set are replaced, by the light version's own: black
 * for a text, its blue for a link. The sender's colours there are the ones the light
 * version shows too.
 *
 * @param {{r: number, g: number, b: number, a: number}} color the text's colour
 * @param {{r: number, g: number, b: number}} behind the background it sits on
 * @param {{themeText: string, themeTextRgb: {r: number, g: number, b: number}, isThemeText: boolean, isThemeLink: boolean}} theme
 *          the theme's text colour, as CSS and as read, and whether the text has the
 *          theme's text or link colour
 * @returns {string|null} the colour to write, or null to keep the sender's
 */
function replacementFor(color, behind, theme) {
  const before = contrast(blend(color, behind), behind);
  let css;
  let rgb;
  if (luminance(behind) < LIGHT_TEXT_BELOW) {
    const grey = toHsl(color).s < GREY_SATURATION;
    css = grey ? theme.themeText : lightenedColor(color, behind);
    rgb = grey ? theme.themeTextRgb : parseColor(css);
  } else if (theme.isThemeText || theme.isThemeLink) {
    css = theme.isThemeLink ? LIGHT_VERSION_LINK : LIGHT_VERSION_TEXT;
    rgb = parseColor(css);
  } else {
    return null;
  }
  return rgb && contrast(rgb, behind) > before ? css : null;
}

/**
 * Give a readable colour to every text of the mail that the dark version left
 * unreadable on the background it sits on. A text that reads already is left as the
 * sender wrote it, and so is a text over a picture or one the sender made transparent.
 * <p>
 * The colour is written as an important inline style, so that it wins over the sender's
 * style sheets and inline styles alike. A link the sender did not colour keeps the
 * theme's link colour on the reader's own background, which the theme chose for it.
 *
 * @param {Document} doc the frame's loaded document
 * @param {{r: number, g: number, b: number}} readerBackground the reader's background,
 *          seen through the frame wherever the mail paints none
 * @param {string} themeTextColor the CSS colour of the theme's text
 * @param {string} themeLinkColor the CSS colour of the theme's links
 * @returns {number} how many elements had their colour changed
 */
export function adaptTextToDarkBackground(doc, readerBackground, themeTextColor, themeLinkColor) {
  const view = doc && doc.defaultView;
  if (!view || !doc.body) {
    return 0;
  }
  const background = readerBackground || DEFAULT_DARK_BACKGROUND;
  const elements = [doc.body, ...doc.body.querySelectorAll('*')]
    .filter(element => !NO_TEXT_TAGS.includes(element.localName) && hasOwnText(element));
  // Every decision is read first and written after, so a colour written on a parent
  // never shows through as the inherited colour of a child still to be read.
  const linkColor = resolvedColor(doc, themeLinkColor);
  const textColor = resolvedColor(doc, themeTextColor);
  const themeTextRgb = parseColor(textColor);
  const changes = [];
  elements.forEach(element => {
    const style = view.getComputedStyle(element);
    const color = parseColor(style.color);
    const behind = color && color.a > 0 && backgroundBehind(element, view, background);
    const isThemeLink = style.color === linkColor && !!element.closest('a, .ec-quoted-toggle');
    const onReaderBackground = behind && ['r', 'g', 'b'].every(channel => behind[channel] === background[channel]);
    if (!behind || (isThemeLink && onReaderBackground)
        || contrast(blend(color, behind), behind) >= MIN_CONTRAST) {
      return;
    }
    const replacement = replacementFor(color, behind, {
      themeText: themeTextColor,
      themeTextRgb,
      isThemeText: style.color === textColor,
      isThemeLink,
    });
    if (replacement) {
      changes.push([element, replacement]);
    }
  });
  changes.forEach(([element, replacement]) => {
    element.style.setProperty('color', replacement, 'important');
    element.setAttribute(ADAPTED_ATTRIBUTE, '');
  });
  return changes.length;
}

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.commons.file.model.FileInfo;
import org.exoplatform.commons.file.model.FileItem;
import org.exoplatform.commons.file.services.FileService;
import org.exoplatform.commons.utils.HTMLSanitizer;
import org.exoplatform.emailConnector.model.EmailSignature;
import org.exoplatform.emailConnector.model.EmailSignatureImage;
import org.exoplatform.emailConnector.model.EmailSignatureLogo;
import org.exoplatform.emailConnector.model.EmailSignatureSetting;
import org.exoplatform.portal.branding.BrandingService;
import org.exoplatform.portal.branding.model.Logo;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadService;

import io.meeds.social.util.JsonUtils;

import lombok.SneakyThrows;

/**
 * The signature service in isolation: what the default is composed of, how
 * hostile profile values are neutralised, what the custom markup is allowed to
 * be, and what a mailbox disconnect leaves behind (nothing).
 */
@SpringBootTest(classes = { EmailSignatureService.class })
@ExtendWith(MockitoExtension.class)
class EmailSignatureServiceTest {

  private static final String TEST_USER = "testuser";

  @MockitoBean
  private SettingService      settingService;

  @MockitoBean
  private IdentityManager     identityManager;

  @MockitoBean
  private BrandingService     brandingService;

  @MockitoBean
  private FileService         fileService;

  @MockitoBean
  private UploadService       uploadService;

  @Autowired
  private EmailSignatureService emailSignatureService;

  /**
   * The default signature composed from a fully filled profile: the name linked
   * to the absolute profile page, the position and company on one line, the
   * city and country, the phone the platform is configured to display, and the
   * company logo pointing at the signature-image endpoint.
   */
  @Test
  void theDefaultSignatureIsComposedFromTheWholeProfile() {
    givenAProfile(profile -> {
      profile.setProperty(Profile.FULL_NAME, "Ada Lovelace");
      profile.setProperty(Profile.POSITION, "CTO");
      profile.setProperty(Profile.COMPANY, "Analytical Engines");
      profile.setProperty(Profile.CITY, "London");
      profile.setProperty(Profile.COUNTRY, "UK");
      profile.setUrl("/portal/dw/profile/ada");
    });
    givenADisplayedPhoneProperty("workPhone", "+44 123 456");
    givenACompanyLogo("company logo bytes");

    String defaultHtml = emailSignatureService.getEmailSignature(TEST_USER).getDefaultHtml();

    assertTrue(defaultHtml.contains("Ada Lovelace"), "the name is there");
    // Bold text, NOT a link. An internal profile address is upcast by the composer's
    // content-link plugin into a removable chip -- the name arrived sitting in a blue
    // box with a cross beside it -- and a profile page redirects an outside recipient
    // to a login screen, so the link was worth nothing to them either.
    assertTrue(defaultHtml.contains("<strong>Ada Lovelace</strong>"), "the name is bold");
    assertFalse(defaultHtml.contains("/portal/dw/profile/ada"), "and is not a link to the profile page");
    assertTrue(defaultHtml.contains("CTO"), "the position is there");
    assertTrue(defaultHtml.contains("Analytical Engines"), "the company is there");
    assertTrue(defaultHtml.contains("London, UK"), "city and country share a line");
    assertTrue(defaultHtml.contains("+44 123 456"), "the displayed phone is resolved through the platform's setting");
    // Blocks, not one run of lines: who, how to reach them, where, then the picture.
    // An empty block disappears rather than leaving a gap.
    assertEquals(4, defaultHtml.split("<p>", -1).length - 1, "who, how to reach them, where, then the picture");
    // The picture is INSIDE the text, and last. Inside, because that is what lets it
    // be dragged next to the name, resized, or deleted for a signature with no picture
    // at all -- none of which is possible for something appended after the text.
    assertTrue(defaultHtml.contains("<img"), "the picture is part of the signature the user edits");
    assertTrue(defaultHtml.indexOf("<img") > defaultHtml.indexOf("Ada Lovelace"), "and it comes after the words");
    assertTrue(defaultHtml.contains(EmailSignatureService.SIGNATURE_IMAGE_PATH),
               "pointing at the address the send path swaps for an embedded part");
    // Also handed over on its own, so the drawer can put it back once deleted.
    assertTrue(emailSignatureService.getEmailSignature(TEST_USER).getLogoHtml().contains(EmailSignatureService.SIGNATURE_IMAGE_PATH),
               "the drawer is given the markup it needs to re-insert the picture");
  }

  /**
   * An almost-empty profile earns an almost-empty signature: the name and the
   * logo, and not one dangling separator or empty line for the fields that are
   * not filled.
   */
  @Test
  void anAlmostEmptyProfileEarnsAnAlmostEmptySignature() {
    givenAProfile(profile -> profile.setProperty(Profile.FULL_NAME, "Ada"));
    givenACompanyLogo("company logo bytes");

    String defaultHtml = emailSignatureService.getEmailSignature(TEST_USER).getDefaultHtml();

    assertTrue(defaultHtml.contains("Ada"), "the name is there");
    assertFalse(defaultHtml.contains("·"), "no separator with nothing on either side of it");
    assertFalse(defaultHtml.contains(", "), "no half-empty location line");
    assertFalse(defaultHtml.contains("null"), "no absent field rendered as the word null");
  }

  /**
   * The position-concat defence: the platform is known to overwrite the
   * position property with a comma-joined concatenation of experiences, and the
   * signature must show a job title, not a career history.
   */
  @Test
  void aConcatenatedPositionIsReducedToItsFirstSegment() {
    givenAProfile(profile -> {
      profile.setProperty(Profile.FULL_NAME, "Ada");
      profile.setProperty(Profile.POSITION, "CTO, Analytical Engines, Differential Dreams Ltd");
    });

    String defaultHtml = emailSignatureService.getEmailSignature(TEST_USER).getDefaultHtml();

    assertTrue(defaultHtml.contains("CTO"), "the first segment is the position");
    assertFalse(defaultHtml.contains("Differential Dreams"), "the concatenated tail stays out of the signature");
  }

  /**
   * The location fallback: with no structured city/country, the free-text
   * location property carries the line; with the structured pair present, it
   * wins and the free text stays out.
   */
  @Test
  void theLocationLineFallsBackToThePlainLocationProperty() {
    givenAProfile(profile -> {
      profile.setProperty(Profile.FULL_NAME, "Ada");
      profile.setProperty(Profile.LOCATION, "Somewhere-upon-Thames");
    });

    String defaultHtml = emailSignatureService.getEmailSignature(TEST_USER).getDefaultHtml();

    assertTrue(defaultHtml.contains("Somewhere-upon-Thames"), "the plain location property is the fallback");
  }

  /**
   * The phone indirection resolves a multivalued property too: a phones-shaped
   * property stores a list of {@code key/value} maps, and the signature reads
   * the first value rather than the list's toString.
   */
  @Test
  void aMultivaluedPhonePropertyIsReadAsItsFirstValue() {
    givenAProfile(profile -> {
      profile.setProperty(Profile.FULL_NAME, "Ada");
      profile.setProperty("phones", List.of(Map.of("key", "work", "value", "+44 987"), Map.of("key", "home", "value", "+44 111")));
    });
    when(settingService.get(eq(Context.GLOBAL), any(Scope.class), eq("UserDisplayedPhonePropertySetting")))
                                                                                                           .thenReturn((SettingValue) SettingValue.create("phones"));

    String defaultHtml = emailSignatureService.getEmailSignature(TEST_USER).getDefaultHtml();

    assertTrue(defaultHtml.contains("+44 987"), "the first stored value is the displayed phone");
    assertFalse(defaultHtml.contains("+44 111"), "and only the first");
    assertFalse(defaultHtml.contains("{"), "never the list's own toString");
  }

  /**
   * No phone setting configured means no phone line — the setting is the ONLY
   * thing that says which property is a phone, so its absence cannot be guessed
   * around.
   */
  @Test
  void noDisplayedPhoneSettingMeansNoPhoneLine() {
    givenAProfile(profile -> {
      profile.setProperty(Profile.FULL_NAME, "Ada");
      profile.setProperty("workPhone", "+44 123 456");
    });

    String defaultHtml = emailSignatureService.getEmailSignature(TEST_USER).getDefaultHtml();

    assertFalse(defaultHtml.contains("+44 123 456"), "no setting, no phone line");
  }

  /**
   * The XSS defence the EXO-89334 lesson demands: profile values are
   * user-editable strings, and a full name that IS an attack must land in the
   * signature as text — visible, harmless, and demonstrably not an element.
   */
  @Test
  void aHostileFullNameArrivesAsTextNotAsAnElement() {
    givenAProfile(profile -> profile.setProperty(Profile.FULL_NAME, "<img src=x onerror=alert(1)>"));

    String defaultHtml = emailSignatureService.getEmailSignature(TEST_USER).getDefaultHtml();

    assertFalse(defaultHtml.contains("<img src=x"), "the payload never becomes markup");
    assertTrue(defaultHtml.contains("&lt;img src=x onerror=alert(1)&gt;"), "it reads as the string it is");
  }

  /**
   * Custom markup is stored as the user wrote it: the markup a sanitizer would
   * strip is in the stored document, and is removed only when it is read.
   */
  @Test
  @SneakyThrows
  void aCustomSignatureIsStoredAsWritten() {
    String written = "<p>fine</p><script>alert(1)</script><img src=x onerror=alert(2)>";
    emailSignatureService.saveEmailSignature(TEST_USER, new EmailSignature(true, written, null, false, null));

    String storedHtml = JsonUtils.fromJsonString(storedSignatureJson(), EmailSignatureSetting.class).getCustomHtml();
    assertEquals(written, storedHtml, "the stored markup is the markup the user wrote");

    givenAStoredSetting(storedSignatureJson());
    String readHtml = emailSignatureService.getEmailSignature(TEST_USER).getCustomHtml();
    assertTrue(readHtml.contains("fine"), "the honest part of the markup survives the read");
    assertFalse(readHtml.contains("<script"), "the script does not");
    assertFalse(readHtml.contains("alert(1)"), "not even as text");
    assertFalse(readHtml.contains("onerror"), "nor the event handler");
  }

  /**
   * The custom markup is sanitized when read, whatever the stored document
   * holds: markup that did not come through the save loses its script and its
   * event handler before the composer or the settings screen gets it.
   */
  @Test
  void aStoredCustomSignatureIsSanitizedWhenRead() {
    givenAStoredSetting("{\"enabled\":true,\"customHtml\":\"<p>fine</p><script>alert(1)</script><img src=x onerror=alert(2)>\"}");

    String customHtml = emailSignatureService.getEmailSignature(TEST_USER).getCustomHtml();

    assertTrue(customHtml.contains("fine"), "the honest part of the markup survives");
    assertFalse(customHtml.contains("<script"), "the script does not");
    assertFalse(customHtml.contains("alert(1)"), "not even as text");
    assertFalse(customHtml.contains("onerror"), "nor the event handler");
    assertFalse(customHtml.contains("alert(2)"), "nor its code");
  }

  /**
   * A signature stored in its sanitized form, as a save did before the markup was
   * stored as written, reads back unchanged: sanitizing it again encodes no
   * entity twice and lets nothing back in. This markup, whose link carries no
   * {@code rel} of its own, is the one such a save left; a link's own {@code rel}
   * value would give way to the sanitizer's.
   */
  @Test
  void aSignatureStoredAlreadySanitizedReadsBackUnchanged() {
    String sanitized = HTMLSanitizer.sanitize("<p>Ada &amp; Co &lt;3 — ada@example.com</p>"
        + "<p><a href=\"https://example.com/?a=1&amp;b=2\" target=\"_blank\">site</a> \"q\" 'a' = +</p>");
    assertEquals(sanitized, HTMLSanitizer.sanitize(sanitized), "the sanitizer is idempotent on this markup");
    givenAStoredSetting(JsonUtils.toJsonString(new EmailSignatureSetting(true, sanitized, null)));

    String readHtml = emailSignatureService.getEmailSignature(TEST_USER).getCustomHtml();

    assertEquals(sanitized, readHtml, "the signature stored sanitized reads back unchanged");
    assertFalse(readHtml.contains("&amp;amp;"), "no ampersand encoded twice");
    assertFalse(readHtml.contains("&amp;#"), "no numeric entity encoded twice");
  }

  /**
   * A link's own {@code rel} is the one markup the sanitizer does not leave
   * alone on a second pass: a read after a fresh save is a first pass, and once
   * the settings screen writes the read value back, every later read is a second
   * pass. Pinned with the sanitizer version this module resolves.
   */
  @Test
  void aLinkRelReadsAsAFirstPassAfterASaveAndAsASecondPassOnceWrittenBack() {
    String plain = "<a href=\"https://example.org/x\" rel=\"noopener\">x</a>";
    String firstPlain = savedThenRead(plain);
    assertEquals("<a href=\"https://example.org/x\" rel=\"noopener nofollow\">x</a>", firstPlain, "first read");
    assertEquals("<a href=\"https://example.org/x\" rel=\"nofollow\">x</a>", savedThenRead(firstPlain), "second read");

    String blank = "<a href=\"https://example.org/x\" rel=\"noopener\" target=\"_blank\">x</a>";
    String firstBlank = savedThenRead(blank);
    assertEquals("<a href=\"https://example.org/x\" rel=\"noopener nofollow noreferrer\" target=\"_blank\">x</a>",
                 firstBlank,
                 "first read");
    assertEquals("<a href=\"https://example.org/x\" target=\"_blank\" rel=\"nofollow noopener noreferrer\">x</a>",
                 savedThenRead(firstBlank),
                 "second read");
  }

  /**
   * The sanitizer's bad-HTML handler can throw an {@link AssertionError}; as
   * unsanitized markup is stored, the read fails closed: no custom markup, never
   * an error to the composer.
   */
  @Test
  void aSignatureTheSanitizerRefusesReadsAsNoCustomMarkup() {
    givenAStoredSetting("{\"enabled\":true,\"customHtml\":\"<p>secret</p>\"}");

    try (MockedStatic<HTMLSanitizer> sanitizer = Mockito.mockStatic(HTMLSanitizer.class)) {
      sanitizer.when(() -> HTMLSanitizer.sanitize(anyString())).thenThrow(new AssertionError("bad html"));

      assertNull(emailSignatureService.getEmailSignature(TEST_USER).getCustomHtml(), "no custom markup");
    }
  }

  /**
   * Markup the sanitizer refuses is refused at save with the 400-contract
   * exception, and nothing is stored: the user is never told it was saved.
   */
  @Test
  void aSignatureTheSanitizerRefusesIsRefusedAtSave() {
    try (MockedStatic<HTMLSanitizer> sanitizer = Mockito.mockStatic(HTMLSanitizer.class)) {
      sanitizer.when(() -> HTMLSanitizer.sanitize(anyString())).thenThrow(new AssertionError("bad html"));

      IllegalArgumentException refusal =
                                       assertThrows(IllegalArgumentException.class,
                                                    () -> emailSignatureService.saveEmailSignature(TEST_USER,
                                                                                                   new EmailSignature(true,
                                                                                                                      "<p>x</p>",
                                                                                                                      null,
                                                                                                                      false, null)));

      assertEquals("emailConnector.signature.refused", refusal.getMessage(), "the message code");
    }
    verify(settingService, never()).set(any(), any(), anyString(), any());
  }

  /**
   * The size cap: markup past 20KB answers the 400-contract exception with its
   * message code, and stores nothing.
   */
  @Test
  void aTooLongCustomSignatureIsRefused() {
    String hugeHtml = "<p>" + "x".repeat(EmailSignatureService.MAX_SIGNATURE_HTML_LENGTH) + "</p>";

    IllegalArgumentException refusal =
                                     assertThrows(IllegalArgumentException.class,
                                                  () -> emailSignatureService.saveEmailSignature(TEST_USER,
                                                                                                 new EmailSignature(true,
                                                                                                                    hugeHtml,
                                                                                                                    null,
                                                                                                                    false, null)));

    assertEquals("emailConnector.signature.tooLong", refusal.getMessage(), "the message code the front-end translates");
    verify(settingService, never()).set(any(), any(), anyString(), any());
  }

  /**
   * The save/get round trip through the settings store: what was saved is what
   * comes back, on the SEPARATE key that keeps it clear of the mailbox
   * settings document and its copy-every-field rebuild.
   */
  @Test
  void whatWasSavedIsWhatComesBack() {
    ArgumentCaptor<SettingValue> stored = ArgumentCaptor.forClass(SettingValue.class);
    emailSignatureService.saveEmailSignature(TEST_USER, new EmailSignature(false, "<p>mine</p>", null, false, null));
    verify(settingService).set(eq(Context.USER.id(TEST_USER)),
                               eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                               eq(EmailSignatureService.EMAIL_SIGNATURE_KEY),
                               stored.capture());
    when(settingService.get(Context.USER.id(TEST_USER),
                            UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                            EmailSignatureService.EMAIL_SIGNATURE_KEY)).thenReturn(stored.getValue());
    givenAProfile(profile -> profile.setProperty(Profile.FULL_NAME, "Ada"));

    EmailSignature readBack = emailSignatureService.getEmailSignature(TEST_USER);

    assertEquals(false, readBack.getEnabled(), "the switch came back");
    assertEquals("<p>mine</p>", readBack.getCustomHtml(), "the markup came back");
    assertNotNull(readBack.getDefaultHtml(), "and the default is computed alongside, never stored");
  }

  /**
   * The image the send path embeds: the user's own file when they set one, the
   * branding logo otherwise, and null when neither has bytes — the send path's
   * signal to remove the image rather than mail a broken frame.
   */
  @Test
  @SneakyThrows
  void theSignatureLogoIsTheCustomFileThenTheCompanyLogoThenNothing() {
    givenACompanyLogo("company logo bytes");
    EmailSignatureLogo companyLogo = emailSignatureService.getSignatureLogo(TEST_USER);
    assertEquals("company logo bytes", new String(companyLogo.bytes(), StandardCharsets.UTF_8),
                 "with nothing stored, the branding logo is the image");

    givenAStoredSetting("{\"enabled\":true,\"logoFileId\":42}");
    givenTheUsersOwnImage(42L);
    when(fileService.getFile(42L)).thenReturn(fileItemOf(42L, "my own logo", "image/jpeg"));
    EmailSignatureLogo customLogo = emailSignatureService.getSignatureLogo(TEST_USER);
    assertEquals("my own logo", new String(customLogo.bytes(), StandardCharsets.UTF_8), "the custom file wins");
    assertEquals("image/jpeg", customLogo.mimeType(), "with its honest content type");

    givenAStoredSetting(null);
    when(brandingService.getLogo()).thenReturn(null);
    assertNull(emailSignatureService.getSignatureLogo(TEST_USER), "no custom file and no branding logo is no image at all");
  }

  /**
   * Uploading an image through the cropper: a fresh file is written (the file
   * id doubles as the URL's cache version), the replaced one is deleted, and
   * the new id is stored.
   */
  @Test
  @SneakyThrows
  void aCroppedUploadReplacesTheSignatureImage(@TempDir Path tempDir) {
    givenAStoredSetting("{\"enabled\":true,\"logoFileId\":42}");
    givenTheUsersOwnImage(42L);
    givenAnUpload("up1", tempDir, "cropped bytes", "image/png");
    when(fileService.writeFile(any(FileItem.class))).thenReturn(fileItemOf(43L, "cropped bytes", "image/png"));

    emailSignatureService.saveSignatureLogo(TEST_USER, "up1");

    verify(fileService).deleteFile(42L);
    ArgumentCaptor<SettingValue> stored = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(eq(Context.USER.id(TEST_USER)),
                               eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                               eq(EmailSignatureService.EMAIL_SIGNATURE_KEY),
                               stored.capture());
    assertTrue(stored.getValue().getValue().toString().contains("43"), "the fresh file's id is what the document holds");
  }

  /**
   * The two refusals of the image upload: an upload that is gone, and a file
   * that is not an image — both the caller's 400, neither a stored change.
   */
  @Test
  @SneakyThrows
  void aDeadOrNonImageUploadIsRefused(@TempDir Path tempDir) {
    assertThrows(IllegalArgumentException.class, () -> emailSignatureService.saveSignatureLogo(TEST_USER, "gone"),
                 "an expired upload cannot become the signature image");

    givenAnUpload("up2", tempDir, "not a picture", "application/pdf");
    assertThrows(IllegalArgumentException.class, () -> emailSignatureService.saveSignatureLogo(TEST_USER, "up2"),
                 "a PDF cannot become the signature image");
    verify(settingService, never()).set(any(), any(), anyString(), any());
  }

  /**
   * The mailbox-disconnect cleanup: the stored document goes, and the user's
   * own image file goes with it — nothing else would ever delete that file.
   */
  @Test
  void disconnectingTheMailboxDeletesTheSignatureAndItsImageFile() {
    givenAStoredSetting("{\"enabled\":true,\"customHtml\":\"<p>mine</p>\",\"logoFileId\":42}");
    givenTheUsersOwnImage(42L);

    emailSignatureService.deleteEmailSignature(TEST_USER);

    verify(fileService).deleteFile(42L);
    verify(settingService).remove(Context.USER.id(TEST_USER),
                                  UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                  EmailSignatureService.EMAIL_SIGNATURE_KEY);
  }

  /**
   * The files a stored image id may name that are not the user's own signature
   * image: another user's image, an image that records no owner, a file of
   * another namespace, a file of another name in the add-on's namespace, and a
   * file that no longer exists.
   *
   * @return one row per such file: its description and its file info (null for
   *         the file that no longer exists)
   */
  static Stream<Arguments> filesThatAreNotTheUsersOwnImage() {
    return Stream.of(Arguments.of("another user's signature image",
                                  fileInfoOf(42L, "emailConnector", "signature-logo", "mary")),
                     Arguments.of("a signature-shaped file that records no owner",
                                  fileInfoOf(42L, "emailConnector", "signature-logo", null)),
                     Arguments.of("a file of another namespace",
                                  fileInfoOf(42L, "otherModule", "signature-logo", TEST_USER)),
                     Arguments.of("another file of the add-on's namespace",
                                  fileInfoOf(42L, "emailConnector", "contact-photo", TEST_USER)),
                     Arguments.of("a file that no longer exists", null));
  }

  /**
   * A stored image id that does not name the user's own signature image is
   * never read: the signature carries the company logo, and the named file's
   * bytes are not even fetched. Each row kills the mutant that drops one of the
   * three conditions, or accepts a file with no recorded owner.
   *
   * @param description what the stored id names
   * @param fileInfo that file's info, as the file store answers it
   */
  @ParameterizedTest(name = "{0}")
  @MethodSource("filesThatAreNotTheUsersOwnImage")
  @SneakyThrows
  void aStoredIdThatIsNotTheUsersOwnImageIsNeverServed(String description, FileInfo fileInfo) {
    givenACompanyLogo("company logo bytes");
    givenAStoredSetting("{\"enabled\":true,\"logoFileId\":42}");
    when(fileService.getFileInfo(42L)).thenReturn(fileInfo);

    EmailSignatureLogo logo = emailSignatureService.getSignatureLogo(TEST_USER);

    assertEquals("company logo bytes", new String(logo.bytes(), StandardCharsets.UTF_8),
                 "the company logo stands in for " + description);
    verify(fileService, never()).getFile(42L);
  }

  /**
   * When the file store fails to answer for the stored image id, the check
   * fails closed: the signature carries the company logo, the named file's
   * bytes are not fetched, and neither removing the image nor disconnecting
   * the mailbox deletes that file.
   */
  @Test
  @SneakyThrows
  void aStoredIdWhoseCheckFailsIsNeitherServedNorDeleted() {
    givenACompanyLogo("company logo bytes");
    givenAStoredSetting("{\"enabled\":true,\"logoFileId\":42}");
    when(fileService.getFileInfo(42L)).thenThrow(new IllegalStateException("file store unavailable"));

    EmailSignatureLogo logo = emailSignatureService.getSignatureLogo(TEST_USER);
    emailSignatureService.deleteSignatureLogo(TEST_USER);
    emailSignatureService.deleteEmailSignature(TEST_USER);

    assertEquals("company logo bytes", new String(logo.bytes(), StandardCharsets.UTF_8),
                 "the company logo stands in for an image that cannot be checked");
    verify(fileService, never()).getFile(42L);
    verify(fileService, never()).deleteFile(42L);
  }

  /**
   * The signature the settings screen and the composer read reports the user's
   * own image as theirs, versioned by its file id.
   */
  @Test
  void theUsersOwnImageIsReportedAsTheCustomImage() {
    givenAProfile(profile -> profile.setProperty(Profile.FULL_NAME, "Ada"));
    givenACompanyLogo("company logo bytes");
    givenAStoredSetting("{\"enabled\":true,\"logoFileId\":42}");
    givenTheUsersOwnImage(42L);

    EmailSignature signature = emailSignatureService.getEmailSignature(TEST_USER);

    assertTrue(signature.isCustomLogo(), "the user's own image is reported as theirs");
    assertTrue(signature.getLogoHtml().contains("?v=42"), "and its file id versions the image address");
  }

  @Test
  void theCompanyLogoFallbackDeclaresTheTypeOfItsBytes() {
    assertEquals("image/svg+xml", companyLogoMimeType("<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8)));
    assertEquals("image/svg+xml", companyLogoMimeType("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8)));
    assertEquals("image/svg+xml", companyLogoMimeType("<!DOCTYPE svg>\n<SVG xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8)),
                 "the type is read whatever the case, as the branding accepted it");
    assertEquals("image/svg+xml", companyLogoMimeType("<!doctype svg><svg/>".getBytes(StandardCharsets.UTF_8)));
    assertEquals("image/jpeg", companyLogoMimeType(new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F', 'I', 'F' }));
    assertEquals("image/png", companyLogoMimeType(new byte[] { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0 }));
    assertEquals("image/png", companyLogoMimeType("not an image".getBytes(StandardCharsets.UTF_8)));
  }

  private String companyLogoMimeType(byte[] data) {
    Logo logo = new Logo();
    logo.setData(data);
    logo.setFileId(7L);
    when(brandingService.getLogo()).thenReturn(logo);
    return emailSignatureService.getSignatureImage(TEST_USER).logo().mimeType();
  }

  /**
   * The signature image comes with the version of the address naming it, read
   * together: the user's own file id when their file is served, the company
   * logo's file id when the company logo is served, a refused id or an
   * unreadable own file included, taken from the company logo file read, and
   * no image without either.
   */
  @Test
  @SneakyThrows
  void theSignatureImageVersionDescribesTheImageServed() {
    Logo companyLogo = new Logo();
    companyLogo.setData("company logo bytes".getBytes(StandardCharsets.UTF_8));
    companyLogo.setFileId(7L);
    when(brandingService.getLogo()).thenReturn(companyLogo);
    // a publication between two reads moves the logo id: the version is the read file's id, never a second read
    lenient().when(brandingService.getLogoId()).thenReturn(8L);
    givenAStoredSetting("{\"enabled\":true,\"logoFileId\":42}");
    givenTheUsersOwnImage(42L);
    when(fileService.getFile(42L)).thenReturn(fileItemOf(42L, "own image bytes", "image/png"));

    EmailSignatureImage own = emailSignatureService.getSignatureImage(TEST_USER);
    assertEquals("own image bytes", new String(own.logo().bytes(), StandardCharsets.UTF_8), "the user's own image");
    assertEquals(42L, own.version(), "versioned by its file id");

    when(fileService.getFile(42L)).thenThrow(new IllegalStateException("file store unavailable"));
    EmailSignatureImage unreadable = emailSignatureService.getSignatureImage(TEST_USER);
    assertEquals("company logo bytes", new String(unreadable.logo().bytes(), StandardCharsets.UTF_8),
                 "the company logo stands in for an unreadable own image");
    assertEquals(7L, unreadable.version(), "versioned by the company logo's id, never by the unreadable file's");

    givenAnotherUsersImage(42L);
    assertEquals(7L, emailSignatureService.getSignatureImage(TEST_USER).version(), "a refused id gives the company logo's");

    when(brandingService.getLogo()).thenReturn(null);
    assertNull(emailSignatureService.getSignatureImage(TEST_USER), "no image, no version");
  }

  /**
   * A stored image id that names another user's image is neither reported as
   * the user's own image nor used as the image address's version: the
   * signature reads as the company logo's.
   */
  @Test
  void aRefusedIdIsNeitherTheCustomImageNorItsVersion() {
    givenAProfile(profile -> profile.setProperty(Profile.FULL_NAME, "Ada"));
    givenACompanyLogo("company logo bytes");
    when(brandingService.getLogoId()).thenReturn(7L);
    givenAStoredSetting("{\"enabled\":true,\"logoFileId\":42}");
    givenAnotherUsersImage(42L);

    EmailSignature signature = emailSignatureService.getEmailSignature(TEST_USER);

    assertFalse(signature.isCustomLogo(), "another user's image is not reported as the user's own");
    assertTrue(signature.getLogoHtml().contains("?v=7"), "the image address carries the company logo's version");
    assertFalse(signature.getLogoHtml().contains("?v=42"), "never the refused file id");
    assertFalse(signature.getDefaultHtml().contains("?v=42"), "in the default signature either");
  }

  /**
   * The company logo's address is versioned by the logo's file id, and its
   * presence is read from that id alone: the logo's content is never loaded to
   * build the markup, and a logo with no file id is no image.
   */
  @Test
  void companyLogoPresenceAndVersionComeFromTheLogoFileId() {
    givenAProfile(profile -> profile.setProperty(Profile.FULL_NAME, "Ada"));
    givenACompanyLogo("company logo bytes");
    when(brandingService.getLastUpdatedTime()).thenReturn(7L);
    when(brandingService.getLogoId()).thenReturn(99L);

    assertTrue(emailSignatureService.getEmailSignature(TEST_USER).getLogoHtml().contains("?v=99"),
               "the logo's file id versions the image address");
    verify(brandingService, never()).getLogo();

    when(brandingService.getLogoId()).thenReturn(null);

    String withoutId = emailSignatureService.getEmailSignature(TEST_USER).getLogoHtml();
    assertFalse(withoutId != null && withoutId.contains(EmailSignatureService.SIGNATURE_IMAGE_PATH),
                "a logo with no file id is no image, whatever the update time");
    verify(brandingService, never()).getLogo();
  }

  /**
   * The image an upload writes records its user as the file's updater, in the
   * add-on's namespace and under the signature image's name: the three marks
   * every later read, send and delete recognises the user's own image by.
   */
  @Test
  @SneakyThrows
  void theWrittenImageCarriesItsOwner(@TempDir Path tempDir) {
    givenAnUpload("up3", tempDir, "cropped bytes", "image/png");
    when(fileService.writeFile(any(FileItem.class))).thenReturn(fileItemOf(43L, "cropped bytes", "image/png"));

    emailSignatureService.saveSignatureLogo(TEST_USER, "up3");

    ArgumentCaptor<FileItem> written = ArgumentCaptor.forClass(FileItem.class);
    verify(fileService).writeFile(written.capture());
    FileInfo writtenInfo = written.getValue().getFileInfo();
    assertEquals(TEST_USER, writtenInfo.getUpdater(), "the user is recorded as the image's owner");
    assertEquals("emailConnector", writtenInfo.getNameSpace(), "in the add-on's namespace");
    assertEquals("signature-logo", writtenInfo.getName(), "under the signature image's name");
  }

  /**
   * Replacing the image never deletes a file the stored id names that is not
   * the user's own image; the fresh file's id takes the stored id's place.
   */
  @Test
  @SneakyThrows
  void replacingTheImageKeepsAFileItDoesNotOwn(@TempDir Path tempDir) {
    givenAStoredSetting("{\"enabled\":true,\"logoFileId\":42}");
    givenAnotherUsersImage(42L);
    givenAnUpload("up4", tempDir, "cropped bytes", "image/png");
    when(fileService.writeFile(any(FileItem.class))).thenReturn(fileItemOf(43L, "cropped bytes", "image/png"));

    emailSignatureService.saveSignatureLogo(TEST_USER, "up4");

    verify(fileService, never()).deleteFile(42L);
    String storedJson = storedSignatureJson();
    assertTrue(storedJson.contains("43"), "the fresh file's id is stored");
    assertFalse(storedJson.contains("42"), "in place of the refused one");
  }

  /**
   * Removing the image deletes the user's own file and forgets its id.
   */
  @Test
  void removingTheImageDeletesTheUsersOwnFile() {
    givenAStoredSetting("{\"enabled\":true,\"logoFileId\":42}");
    givenTheUsersOwnImage(42L);

    emailSignatureService.deleteSignatureLogo(TEST_USER);

    verify(fileService).deleteFile(42L);
    assertFalse(storedSignatureJson().contains("42"), "the id is forgotten");
  }

  /**
   * Removing the image never deletes a file the stored id names that is not
   * the user's own image, and forgets that id all the same.
   */
  @Test
  void removingTheImageKeepsAFileItDoesNotOwnAndForgetsTheId() {
    givenAStoredSetting("{\"enabled\":true,\"logoFileId\":42}");
    givenAnotherUsersImage(42L);

    emailSignatureService.deleteSignatureLogo(TEST_USER);

    verify(fileService, never()).deleteFile(42L);
    assertFalse(storedSignatureJson().contains("42"), "the refused id is forgotten");
  }

  /**
   * The mailbox-disconnect cleanup, which the connector-wide disconnection and
   * cleanup run per user too, never deletes a file the stored id names that is
   * not the user's own image; the stored document still goes.
   */
  @Test
  void disconnectingTheMailboxKeepsAFileItDoesNotOwn() {
    givenAStoredSetting("{\"enabled\":true,\"logoFileId\":42}");
    givenAnotherUsersImage(42L);

    emailSignatureService.deleteEmailSignature(TEST_USER);

    verify(fileService, never()).deleteFile(42L);
    verify(settingService).remove(Context.USER.id(TEST_USER),
                                  UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                                  EmailSignatureService.EMAIL_SIGNATURE_KEY);
  }

  /**
   * A profile for the test user, shaped by the given customizer.
   *
   * @param customizer what the profile should carry
   */
  private void givenAProfile(java.util.function.Consumer<Profile> customizer) {
    Identity identity = new Identity("organization", TEST_USER);
    Profile profile = new Profile(identity);
    customizer.accept(profile);
    identity.setProfile(profile);
    when(identityManager.getOrCreateUserIdentity(TEST_USER)).thenReturn(identity);
  }

  /**
   * Configures the platform's displayed-phone indirection: the global setting
   * names the property, the profile carries the value.
   *
   * @param propertyName the profile property the setting names
   * @param phone the value that property holds
   */
  private void givenADisplayedPhoneProperty(String propertyName, String phone) {
    when(settingService.get(eq(Context.GLOBAL), any(Scope.class), eq("UserDisplayedPhonePropertySetting")))
                                                                                                           .thenReturn((SettingValue) SettingValue.create(propertyName));
    Identity identity = identityManager.getOrCreateUserIdentity(TEST_USER);
    identity.getProfile().setProperty(propertyName, phone);
  }

  /**
   * A branding logo with the given bytes.
   *
   * @param content what the logo file holds
   */
  private void givenACompanyLogo(String content) {
    Logo logo = new Logo();
    logo.setData(content.getBytes(StandardCharsets.UTF_8));
    when(brandingService.getLogo()).thenReturn(logo);
    lenient().when(brandingService.getLogoId()).thenReturn(1L);
  }

  /**
   * A stored signature document, or none when null.
   *
   * @param json the stored document
   */
  private void givenAStoredSetting(String json) {
    when(settingService.get(Context.USER.id(TEST_USER),
                            UserEmailSettingService.EMAIL_CONNECTOR_SCOPE,
                            EmailSignatureService.EMAIL_SIGNATURE_KEY))
                                                                      .thenReturn(json == null ? null
                                                                                               : (SettingValue) SettingValue.create(json));
  }

  /**
   * An upload the cropper would have produced, as a real temporary file so the
   * service's byte read is the real one.
   *
   * @param uploadId the upload's id
   * @param tempDir where the file may live
   * @param content the uploaded bytes
   * @param mimeType the uploaded type
   */
  @SneakyThrows
  private void givenAnUpload(String uploadId, Path tempDir, String content, String mimeType) {
    Path file = tempDir.resolve(uploadId + ".bin");
    Files.writeString(file, content);
    UploadResource upload = new UploadResource(uploadId);
    upload.setStoreLocation(file.toString());
    upload.setMimeType(mimeType);
    when(uploadService.getUploadResource(uploadId)).thenReturn(upload);
  }

  /**
   * A {@link FileItem} over the given text, with its file info carrying the id
   * and content type the service reads back.
   *
   * @param fileId the stored file's id
   * @param content the bytes the file holds
   * @param mimeType its content type
   * @return the file item
   */
  @SneakyThrows
  private FileItem fileItemOf(long fileId, String content, String mimeType) {
    FileItem fileItem = new FileItem(fileId,
                                     "signature-logo",
                                     mimeType,
                                     "emailConnector",
                                     content.length(),
                                     new Date(),
                                     TEST_USER,
                                     false,
                                     new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
    FileInfo fileInfo = fileItem.getFileInfo();
    fileInfo.setId(fileId);
    return fileItem;
  }

  /**
   * The file store's answer for a file that is the test user's own signature
   * image.
   *
   * @param fileId the stored file's id
   */
  private void givenTheUsersOwnImage(long fileId) {
    when(fileService.getFileInfo(fileId)).thenReturn(fileInfoOf(fileId, "emailConnector", "signature-logo", TEST_USER));
  }

  /**
   * The file store's answer for a file that is another user's signature image.
   *
   * @param fileId the stored file's id
   */
  private void givenAnotherUsersImage(long fileId) {
    when(fileService.getFileInfo(fileId)).thenReturn(fileInfoOf(fileId, "emailConnector", "signature-logo", "mary"));
  }

  /**
   * A stored file's info.
   *
   * @param fileId the file's id
   * @param nameSpace its namespace
   * @param name its name
   * @param updater the user recorded as its updater, null for none
   * @return the file info
   */
  private static FileInfo fileInfoOf(long fileId, String nameSpace, String name, String updater) {
    return new FileInfo(fileId, name, "image/png", nameSpace, 3, new Date(), updater, "checksum", false);
  }

  /**
   * The signature document the service stored, as JSON.
   *
   * @return the stored document
   */
  private String storedSignatureJson() {
    ArgumentCaptor<SettingValue> stored = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(eq(Context.USER.id(TEST_USER)),
                               eq(UserEmailSettingService.EMAIL_CONNECTOR_SCOPE),
                               eq(EmailSignatureService.EMAIL_SIGNATURE_KEY),
                               stored.capture());
    return stored.getValue().getValue().toString();
  }

  /**
   * Saves the markup, then reads it back as the settings screen does.
   *
   * @param html the markup submitted
   * @return the markup the read returned
   */
  private String savedThenRead(String html) {
    Mockito.reset(settingService);
    emailSignatureService.saveEmailSignature(TEST_USER, new EmailSignature(true, html, null, false, null));
    givenAStoredSetting(storedSignatureJson());
    return emailSignatureService.getEmailSignature(TEST_USER).getCustomHtml();
  }
}

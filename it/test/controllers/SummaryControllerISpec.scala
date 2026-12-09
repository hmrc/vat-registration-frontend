/*
 * Copyright 2017 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package controllers

import connectors.RegistrationApiConnector.nrsSubmissionPayloadKey
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import itutil.ControllerISpec
import models.ApiKey
import com.github.tomakehurst.wiremock.client.WireMock.{getRequestedFor, putRequestedFor, urlPathEqualTo, verify}
import models.PersonalDetails
import models.api._
import models.external.upscan.{Ready, UploadDetails, UpscanDetails}
import org.jsoup.Jsoup
import org.jsoup.nodes.{Document, Element}
import play.api.http.HeaderNames
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._

import java.time.LocalDateTime
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

class SummaryControllerISpec extends ControllerISpec {

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  "GET Summary page" should {
    "display the summary page correctly" in new Setup {
      implicit val key: ApiKey[String] = nrsSubmissionPayloadKey
      val nrsSubmissionPayload = "nrsSubmissionPayload"
      given()
        .user.isAuthorised()
        .registrationApi.replaceSectionWithoutCheckingData(nrsSubmissionPayload)
        .registrationApi.getRegistration(fullVatSchemeAttachment)
        .attachmentsApi.getAttachments(attachments = List(
          Attachment1614a,
          Attachment1614h
        ))
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val response: Future[WSResponse] = buildClient("/check-confirm-answers").get()
      whenReady(response) { res =>
        res.status mustBe 200
        val document = Jsoup.parse(res.body)
        document.title() mustBe "Check your answers before sending your application - Register for VAT - GOV.UK"
        document.select("h1").first().text() mustBe "Check your answers before sending your application"
      }
    }

    "display the summary page correctly for a NETP" in new Setup {
      implicit val key: ApiKey[String] = nrsSubmissionPayloadKey
      val nrsSubmissionPayload = "nrsSubmissionPayload"
      given()
        .user.isAuthorised()
        .registrationApi.replaceSectionWithoutCheckingData(nrsSubmissionPayload)
        .registrationApi.getRegistration(fullVatSchemeAttachmentNETP)
        .attachmentsApi.getAttachments(attachments = List(
          Attachment1614a,
          Attachment1614h
        ))
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val response: Future[WSResponse] = buildClient("/check-confirm-answers").get()
      whenReady(response) { res =>
        res.status mustBe 200
        val document = Jsoup.parse(res.body)
        document.title() mustBe "Check your answers before sending your application - Register for VAT - GOV.UK"
        document.select("h1").first().text() mustBe "Check your answers before sending your application"
      }
    }
  }

  "GET Summary page additional documents section" should {
    val cyaUrl = "/check-confirm-answers"
    val additionalDocumentsHeading = "Additional documents"
    val nrsPayloadUrl = s"/vatreg/registrations/1/sections/${nrsSubmissionPayloadKey.key}"
    val upscanDetailsUrl = "/vatreg/1/upscan-file-details"
    implicit val nrsKey: ApiKey[String] = nrsSubmissionPayloadKey

    def personalDetails(first: String, last: String): PersonalDetails =
      PersonalDetails(first, last, nino = None, identifiersMatch = true)

    def schemeWith(method: Option[AttachmentMethod]): VatScheme =
      fullVatSchemeAttachment.copy(
        attachments = fullVatSchemeAttachment.attachments.map(_.copy(method = method)),
        applicantDetails = fullVatSchemeAttachment.applicantDetails.map(_.copy(personalDetails = Some(personalDetails("Alice", "Applicant")))),
        transactorDetails = fullVatSchemeAttachment.transactorDetails.map(_.copy(personalDetails = Some(personalDetails("Tom", "Transactor"))))
      )

    def readyUpload(attachmentType: AttachmentType, reference: String, fileName: String): UpscanDetails =
      UpscanDetails(
        attachmentType = attachmentType,
        reference = reference,
        fileStatus = Ready,
        uploadDetails = Some(UploadDetails(fileName, "application/pdf", LocalDateTime.of(2026, 1, 1, 0, 0), "checksum", 1))
      )

    def sectionHeadings(doc: Document): List[String] =
      doc.select(".govuk-accordion__section-button").asScala.toList.map(_.text)

    def additionalDocumentsContent(doc: Document): Element = {
      val matching = doc.select(".govuk-accordion__section").asScala.toList
        .filter(_.select(".govuk-accordion__section-button").text == additionalDocumentsHeading)
      matching.size mustBe 1
      matching.flatMap(_.select(".govuk-accordion__section-content").asScala.toList).headOption.getOrElse(fail("no section content"))
    }

    def rowFor(doc: Document, hrefSuffix: String): Element =
      additionalDocumentsContent(doc).select("a[href$=\"" + hrefSuffix + "\"]").first().closest(".govuk-summary-list__row")

    def verifyNoNrsStore(): Unit = verify(0, putRequestedFor(urlPathEqualTo(nrsPayloadUrl)))

    val uploadedFiles = List(
      readyUpload(VAT2, "ref-vat2", "vat2-file.pdf"),
      readyUpload(PrimaryIdentityEvidence, "ref-primary", "primary-id.pdf"),
      readyUpload(ExtraIdentityEvidence, "ref-extra", "extra-id.pdf"),
      readyUpload(PrimaryTransactorIdentityEvidence, "ref-tprimary", "transactor-primary.pdf"),
      readyUpload(ExtraTransactorIdentityEvidence, "ref-textra", "transactor-extra.pdf")
    )

    "not show the section or call upscan when the switch is at its production value (A1)" in new Setup {
      given()
        .user.isAuthorised()
        .registrationApi.replaceSectionWithoutCheckingData("nrsSubmissionPayload")
        .registrationApi.getRegistration(schemeWith(Some(Upload)))
        .attachmentsApi.getAttachments(attachments = List(VAT2))
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
        .upscanApi.fetchAllUpscanDetails(uploadedFiles)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(cyaUrl).get())

      res.status mustBe OK
      sectionHeadings(Jsoup.parse(res.body)) must not contain additionalDocumentsHeading
      verify(0, getRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
    }

    "not show the section when nothing is required (A2)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .registrationApi.replaceSectionWithoutCheckingData("nrsSubmissionPayload")
        .registrationApi.getRegistration(schemeWith(Some(Upload)))
        .attachmentsApi.getAttachments(attachments = List.empty)
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
        .upscanApi.fetchAllUpscanDetails(uploadedFiles)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(cyaUrl).get())

      res.status mustBe OK
      sectionHeadings(Jsoup.parse(res.body)) must not contain additionalDocumentsHeading
      verify(0, getRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
    }

    "show only the method row for Post, last in the accordion (A3)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .registrationApi.replaceSectionWithoutCheckingData("nrsSubmissionPayload")
        .registrationApi.getRegistration(schemeWith(Some(Post)))
        .attachmentsApi.getAttachments(attachments = List(VAT2))
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(cyaUrl).get())

      res.status mustBe OK
      val doc = Jsoup.parse(res.body)
      sectionHeadings(doc).lastOption mustBe Some(additionalDocumentsHeading)
      val content = additionalDocumentsContent(doc)
      content.select(".govuk-summary-list__row").size mustBe 1
      val methodRow = rowFor(doc, "/attachment-method")
      methodRow.select(".govuk-summary-list__key").text mustBe "Method of submission"
      methodRow.select(".govuk-summary-list__value").text mustBe "Post"
      content.select("h3").size mustBe 0
      verify(0, getRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
    }

    "show the method row and one row per document for Upload (A4, A5)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .registrationApi.replaceSectionWithoutCheckingData("nrsSubmissionPayload")
        .registrationApi.getRegistration(schemeWith(Some(Upload)))
        .attachmentsApi.getAttachments(attachments = List(VAT2, IdentityEvidence, TransactorIdentityEvidence))
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
        .upscanApi.fetchAllUpscanDetails(uploadedFiles)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(cyaUrl).get())

      res.status mustBe OK
      val doc = Jsoup.parse(res.body)
      sectionHeadings(doc).lastOption mustBe Some(additionalDocumentsHeading)
      val methodRow = rowFor(doc, "/post-documents-change?source=check-your-answers")
      methodRow.select(".govuk-summary-list__value").text mustBe "Upload"
      additionalDocumentsContent(doc).select("h3").text mustBe "Uploaded documents"

      val expected = List(
        ("VAT2", "VAT2", "vat2-file.pdf"),
        ("primaryIdentityEvidence", "Proof of identity for Alice Applicant", "primary-id.pdf"),
        ("extraIdentityEvidence", "Identity evidence for Alice Applicant", "extra-id.pdf"),
        ("primaryTransactorIdentityEvidence", "Proof of identity for Tom Transactor", "transactor-primary.pdf"),
        ("extraTransactorIdentityEvidence", "Identity evidence for Tom Transactor", "transactor-extra.pdf")
      )
      expected.foreach { case (token, label, fileName) =>
        val href =
          if (token.startsWith("extra")) s"/register-for-vat/upload-summary/upload/$token?source=check-your-answers"
          else s"/register-for-vat/upload-summary?source=check-your-answers#upload-row-$token"
        val row = rowFor(doc, href)
        row.select(".govuk-summary-list__key").text mustBe label
        row.select(".govuk-summary-list__value").text mustBe fileName
        row.select("a").attr("href") mustBe href
        row.select("a .govuk-visually-hidden").text mustBe label
      }
    }

    "redirect to the task list before reaching the section, without storing the NRS record, when an identity name is missing (A8, gate)" in new Setup {
      enable(VrsNewAttachmentJourney)
      val noApplicantName = schemeWith(Some(Upload)).copy(
        applicantDetails = fullVatSchemeAttachment.applicantDetails.map(_.copy(personalDetails = None))
      )
      given()
        .user.isAuthorised()
        .registrationApi.replaceSectionWithoutCheckingData("nrsSubmissionPayload")
        .registrationApi.getRegistration(noApplicantName)
        .attachmentsApi.getAttachments(attachments = List(IdentityEvidence))
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
        .upscanApi.fetchAllUpscanDetails(uploadedFiles)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(cyaUrl).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(controllers.routes.TaskListController.show.url)
      verifyNoNrsStore()
      verify(0, getRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
    }

    "redirect to the task list when the method is unset (A10)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .registrationApi.replaceSectionWithoutCheckingData("nrsSubmissionPayload")
        .registrationApi.getRegistration(schemeWith(None))
        .attachmentsApi.getAttachments(attachments = List(VAT2))
        .attachmentsApi.getIncompleteAttachments(attachments = List(VAT2))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(cyaUrl).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(controllers.routes.TaskListController.show.url)
    }

    "return 500 when the attachment list fails with a server error (A11)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .registrationApi.getRegistration(schemeWith(Some(Upload)))
        .attachmentsApi.getAttachmentsFails(INTERNAL_SERVER_ERROR)
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(cyaUrl).get()).status mustBe INTERNAL_SERVER_ERROR
    }

    "return 500 when the attachment list is not found (A12)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .registrationApi.getRegistration(schemeWith(Some(Upload)))
        .attachmentsApi.getAttachmentsFails(NOT_FOUND)
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(cyaUrl).get()).status mustBe INTERNAL_SERVER_ERROR
    }

    "return 500 and not store the NRS record when the upscan details fail with a server error (A13)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .registrationApi.replaceSectionWithoutCheckingData("nrsSubmissionPayload")
        .registrationApi.getRegistration(schemeWith(Some(Upload)))
        .attachmentsApi.getAttachments(attachments = List(VAT2))
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
        .upscanApi.fetchAllUpscanDetailsFails(INTERNAL_SERVER_ERROR)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(cyaUrl).get()).status mustBe INTERNAL_SERVER_ERROR
      verifyNoNrsStore()
    }

    "return 500 when the upscan details are not found (A14)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .registrationApi.replaceSectionWithoutCheckingData("nrsSubmissionPayload")
        .registrationApi.getRegistration(schemeWith(Some(Upload)))
        .attachmentsApi.getAttachments(attachments = List(VAT2))
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
        .upscanApi.fetchAllUpscanDetailsFails(NOT_FOUND)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(cyaUrl).get()).status mustBe INTERNAL_SERVER_ERROR
      verifyNoNrsStore()
    }

    "return 500 when the incomplete attachment list fails (A15)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .registrationApi.getRegistration(schemeWith(Some(Upload)))
        .attachmentsApi.getAttachments(attachments = List(VAT2))
        .attachmentsApi.getIncompleteAttachmentsFails(INTERNAL_SERVER_ERROR)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(cyaUrl).get()).status mustBe INTERNAL_SERVER_ERROR
    }

    "return 500 when storing the NRS record fails (A16)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .registrationApi.replaceSectionFails[String]()
        .registrationApi.getRegistration(schemeWith(Some(Upload)))
        .attachmentsApi.getAttachments(attachments = List(VAT2))
        .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
        .upscanApi.fetchAllUpscanDetails(uploadedFiles)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(cyaUrl).get()).status mustBe INTERNAL_SERVER_ERROR
    }
  }

  "POST Summary Page" should {
    "redirect to the confirmation page" when {
      "the submission succeeds" in new Setup {
        given()
          .user.isAuthorised()
          .registrationApi.getRegistration(fullVatSchemeAttachment)
          .attachmentsApi.getAttachments(attachments = List(
            Attachment1614a,
            Attachment1614h
          ))
          .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
          .vatRegistration.submit(s"/vatreg/${fullVatSchemeAttachment.registrationId}/submit-registration", OK)

        insertCurrentProfileIntoDb(currentProfileIncorp, sessionString)

        val response: Future[WSResponse] = buildClient("/check-confirm-answers").post(Map("" -> Seq("")))

        whenReady(response) { res =>
          res.status mustBe SEE_OTHER
          res.header(HeaderNames.LOCATION) mustBe Some(controllers.routes.ApplicationSubmissionController.show.url)
        }
      }
    }

    "redirect to the cover letter preview page" when {
      "the submission succeeds, the attachment method is Post and VrsNewAttachmentJourney is enabled" in new Setup {
        enable(VrsNewAttachmentJourney)

        given()
          .user.isAuthorised()
          .registrationApi.getRegistration(
            fullVatSchemeAttachment.copy(attachments = fullVatSchemeAttachment.attachments.map(_.copy(method = Some(Post))))
          )
          .attachmentsApi.getAttachments(attachments = List(
            Attachment1614a,
            Attachment1614h
          ))
          .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
          .vatRegistration.submit(s"/vatreg/${fullVatSchemeAttachment.registrationId}/submit-registration", OK)

        insertCurrentProfileIntoDb(currentProfileIncorp, sessionString)

        val response: Future[WSResponse] = buildClient("/check-confirm-answers").post(Map("" -> Seq("")))

        whenReady(response) { res =>
          res.status mustBe SEE_OTHER
          res.header(HeaderNames.LOCATION) mustBe Some(controllers.attachments.routes.CoverLetterPreviewController.show.url)
        }
      }
    }

    "redirect to the confirmation page instead of the cover letter preview page" when {
      "the submission succeeds, the attachment method is Post and VrsNewAttachmentJourney is disabled" in new Setup {
        disable(VrsNewAttachmentJourney)

        given()
          .user.isAuthorised()
          .registrationApi.getRegistration(
            fullVatSchemeAttachment.copy(attachments = fullVatSchemeAttachment.attachments.map(_.copy(method = Some(Post))))
          )
          .attachmentsApi.getAttachments(attachments = List(
            Attachment1614a,
            Attachment1614h
          ))
          .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
          .vatRegistration.submit(s"/vatreg/${fullVatSchemeAttachment.registrationId}/submit-registration", OK)

        insertCurrentProfileIntoDb(currentProfileIncorp, sessionString)

        val response: Future[WSResponse] = buildClient("/check-confirm-answers").post(Map("" -> Seq("")))

        whenReady(response) { res =>
          res.status mustBe SEE_OTHER
          res.header(HeaderNames.LOCATION) mustBe Some(controllers.routes.ApplicationSubmissionController.show.url)
        }
      }
    }

    "redirect to the already submitted kickout page" when {
      "the submission is already submitted" in new Setup {
        given()
          .user.isAuthorised()
          .registrationApi.getRegistration(fullVatSchemeAttachment)
          .attachmentsApi.getAttachments(attachments = List(
            Attachment1614a,
            Attachment1614h
          ))
          .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
          .vatRegistration.submit(s"/vatreg/${fullVatSchemeAttachment.registrationId}/submit-registration", CONFLICT)

        insertCurrentProfileIntoDb(currentProfileIncorp, sessionString)

        val response: Future[WSResponse] = buildClient("/check-confirm-answers").post(Map("" -> Seq("")))

        whenReady(response) { res =>
          res.status mustBe SEE_OTHER
          res.header(HeaderNames.LOCATION) mustBe Some(controllers.errors.routes.ErrorController.alreadySubmitted.url)
        }
      }
    }

    "redirect to the submission in progress page" when {
      "the submission is already in progress" in new Setup {
        given()
          .user.isAuthorised()
          .registrationApi.getRegistration(fullVatSchemeAttachment)
          .attachmentsApi.getAttachments(attachments = List(
            Attachment1614a,
            Attachment1614h
          ))
          .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
          .vatRegistration.submit(s"/vatreg/${fullVatSchemeAttachment.registrationId}/submit-registration", TOO_MANY_REQUESTS)

        insertCurrentProfileIntoDb(currentProfileIncorp, sessionString)

        val response: Future[WSResponse] = buildClient("/check-confirm-answers").post(Map("" -> Seq("")))

        whenReady(response) { res =>
          res.status mustBe SEE_OTHER
          res.header(HeaderNames.LOCATION) mustBe Some(controllers.routes.SubmissionInProgressController.show.url)
        }
      }
    }

    "redirect to the submission failed page" when {
      "the submission failed with a bad request" in new Setup {
        given()
          .user.isAuthorised()
          .registrationApi.getRegistration(fullVatSchemeAttachment)
          .attachmentsApi.getAttachments(attachments = List(
            Attachment1614a,
            Attachment1614h
          ))
          .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
          .vatRegistration.submit(s"/vatreg/${fullVatSchemeAttachment.registrationId}/submit-registration", BAD_REQUEST)

        insertCurrentProfileIntoDb(currentProfileIncorp, sessionString)

        val response: Future[WSResponse] = buildClient("/check-confirm-answers").post(Map("" -> Seq("")))

        whenReady(response) { res =>
          res.status mustBe SEE_OTHER
          res.header(HeaderNames.LOCATION) mustBe Some(controllers.errors.routes.ErrorController.submissionFailed.url)
        }
      }
    }

    "redirect to the submission failed retryable page" when {
      "the submission fails with a 500 series status" in new Setup {
        given()
          .user.isAuthorised()
          .registrationApi.getRegistration(fullVatSchemeAttachment)
          .attachmentsApi.getAttachments(attachments = List(
            Attachment1614a,
            Attachment1614h
          ))
          .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
          .vatRegistration.submit(s"/vatreg/${fullVatSchemeAttachment.registrationId}/submit-registration", INTERNAL_SERVER_ERROR)

        insertCurrentProfileIntoDb(currentProfileIncorp, sessionString)

        val response: Future[WSResponse] = buildClient("/check-confirm-answers").post(Map("" -> Seq("")))

        whenReady(response) { res =>
          res.status mustBe SEE_OTHER
          res.header(HeaderNames.LOCATION) mustBe Some(controllers.errors.routes.ErrorController.submissionRetryable.url)
        }
      }
    }

    "redirect to the contact OSH page" when {
      "the submission fails with a 500 series status" in new Setup {
        given()
          .user.isAuthorised()
          .registrationApi.getRegistration(fullVatSchemeAttachment)
          .attachmentsApi.getAttachments(attachments = List(
            Attachment1614a,
            Attachment1614h
          ))
          .attachmentsApi.getIncompleteAttachments(attachments = List.empty)
          .vatRegistration.submit(s"/vatreg/${fullVatSchemeAttachment.registrationId}/submit-registration", UNPROCESSABLE_ENTITY)

        insertCurrentProfileIntoDb(currentProfileIncorp, sessionString)

        val response: Future[WSResponse] = buildClient("/check-confirm-answers").post(Map("" -> Seq("")))

        whenReady(response) { res =>
          res.status mustBe SEE_OTHER
          res.header(HeaderNames.LOCATION) mustBe Some(controllers.errors.routes.ErrorController.contact.url)
        }
      }
    }
  }
}
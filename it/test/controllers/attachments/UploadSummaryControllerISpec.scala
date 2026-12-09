/*
 * Copyright 2026 HM Revenue & Customs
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

package controllers.attachments

import com.github.tomakehurst.wiremock.client.WireMock.{get, getRequestedFor, serverError, stubFor, urlPathEqualTo, urlPathMatching, verify}
import controllers.fileupload.{CheckYourAnswersReturn, routes}
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import itutil.ControllerISpec
import models.{ApplicantDetails, TransactorDetails}
import models.api._
import models.external.upscan._
import org.jsoup.Jsoup
import play.api.http.HeaderNames
import play.api.libs.json.Format
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._
import support.SessionCookieBaker

import java.time.LocalDateTime
import scala.jdk.CollectionConverters._

class UploadSummaryControllerISpec extends ControllerISpec {

  implicit val applicantDetailsFormat: Format[ApplicantDetails] = ApplicantDetails.apiFormat(UkCompany)

  val url = "/upload-summary"

  val returnFlag: String = CheckYourAnswersReturn.sessionKey
  val cyaSourceQuery = s"?${CheckYourAnswersReturn.query}"

  def cookieWithFlag(registrationId: String): (String, String) =
    HeaderNames.COOKIE -> SessionCookieBaker.cookieValue(SessionCookieBaker.cookieData() + (returnFlag -> registrationId))

  def flagIn(res: WSResponse): Option[String] =
    res.cookie("mdtp").map(SessionCookieBaker.getCookieData).flatMap(_.collectFirst { case (key, value) if key.endsWith(returnFlag) => value })

  def givenSingleCompleteDocument(): Unit =
    given()
      .user.isAuthorised()
      .attachmentsApi.getAttachments(List(VAT2))
      .attachmentsApi.getIncompleteAttachments(Nil)
      .upscanApi.fetchAllUpscanDetails(List(UpscanDetails(VAT2, "vat2-ref", None, Ready, uploadDetails("vat2.pdf"))))

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  def uploadDetails(fileName: String): Option[UploadDetails] =
    Some(UploadDetails(fileName, "application/pdf", LocalDateTime.now(), "checksum", 100))

  val applicantFullName = "testFirstName testLastName"

  val required: List[AttachmentType] = List(IdentityEvidence, VAT2, VAT51, TaxRepresentativeAuthorisation, VAT5L)
  val incomplete: List[AttachmentType] = List(ExtraIdentityEvidence, ExtraIdentityEvidence, VAT2, TaxRepresentativeAuthorisation, VAT5L)
  val upscanDetailsList: List[UpscanDetails] = List(
    UpscanDetails(attachmentType = VAT51, reference = "vat51-ref", fileStatus = Ready, uploadDetails = uploadDetails("vat51.pdf")),
    UpscanDetails(attachmentType = VAT2, reference = "vat2-in-progress-ref", fileStatus = InProgress, uploadDetails = uploadDetails("never-chosen.pdf")),
    UpscanDetails(attachmentType = TaxRepresentativeAuthorisation, reference = "vat1tr-failed-ref", fileStatus = Failed,
      failureDetails = Some(FailureDetails(FailureDetails.quarantineKey, "virus"))),
    UpscanDetails(attachmentType = PrimaryIdentityEvidence, reference = "passport-ref", fileStatus = Ready, uploadDetails = uploadDetails("passport.pdf"))
  )

  "GET /register-for-vat/upload-summary" when {

    "attachments are required with a mixture of upscan statuses" must {
      "render a row per document with the right links, tags and file names, an error summary and a disabled Continue" in new Setup {
        enable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .attachmentsApi.getAttachments(required)
          .attachmentsApi.getIncompleteAttachments(incomplete)
          .upscanApi.fetchAllUpscanDetails(upscanDetailsList)
          .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))
          .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).get())
        res.status mustBe OK

        val doc = Jsoup.parse(res.body)
        val rows = doc.select("dl.govuk-summary-list > div.govuk-summary-list__row").asScala.toList.map { row =>
          (
            row.select("dt").text,
            row.select("dd.govuk-summary-list__value p").asScala.toList.map(_.text),
            row.select("strong.govuk-tag").text,
            row.select("dd.govuk-summary-list__actions a").asScala.toList.map(a => (a.text, a.attr("href")))
          )
        }

        rows mustBe List(
          ("VAT2", Nil, "Not started", List(("Upload VAT2", routes.UploadAttachmentController.show("VAT2").url))),
          ("VAT50/51", List("vat51.pdf"), "Completed", List(("Remove VAT50/51", routes.RemoveDocumentController.show("vat51-ref").url))),
          ("VAT1TR Error: The selected file contains a virus", Nil, "Not uploaded",
            List(("Remove VAT1TR", routes.RemoveDocumentController.show("vat1tr-failed-ref").url))),
          ("VAT5L", Nil, "Not started", List(("Upload VAT5L", routes.UploadAttachmentController.show("VAT5L").url))),
          (s"Proof of identity for $applicantFullName", List("passport.pdf"), "Completed",
            List((s"Remove Proof of identity for $applicantFullName", routes.RemoveDocumentController.show("passport-ref").url))),
          (s"Identity evidence for $applicantFullName", Nil, "Not started",
            List((s"Upload Identity evidence for $applicantFullName", routes.UploadAttachmentController.show("extraIdentityEvidence").url)))
        )
        doc.select(".govuk-error-summary__list a").asScala.toList.map(a => (a.text, a.attr("href"))) mustBe
          List(("The selected file contains a virus", "#upload-row-taxRepresentativeAuthorisation-action"))
        doc.select("form[action$=summary-continue] button").asScala.toList.map(_.hasAttr("disabled")) mustBe List(true)
      }
    }

    "both identity parents are required" must {
      "label each pair with its own person's name, the transactor's name coming from the transactor details" in new Setup {
        val transactorFullName = "Tara Transactor"
        enable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .attachmentsApi.getAttachments(List(IdentityEvidence, TransactorIdentityEvidence))
          .attachmentsApi.getIncompleteAttachments(List(
            ExtraIdentityEvidence, ExtraIdentityEvidence,
            PrimaryTransactorIdentityEvidence, ExtraTransactorIdentityEvidence, ExtraTransactorIdentityEvidence
          ))
          .upscanApi.fetchAllUpscanDetails(List(
            UpscanDetails(attachmentType = PrimaryIdentityEvidence, reference = "applicant-passport-ref", fileStatus = Ready, uploadDetails = uploadDetails("applicant-passport.pdf"))
          ))
          .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))
          .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))
          .registrationApi.getSection[TransactorDetails](Some(validTransactorDetails.copy(
            personalDetails = validTransactorDetails.personalDetails.map(_.copy(firstName = "Tara", lastName = "Transactor"))
          )))

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).get())
        res.status mustBe OK

        val doc = Jsoup.parse(res.body)
        val rows = doc.select("dl.govuk-summary-list > div.govuk-summary-list__row").asScala.toList.map { row =>
          (
            row.select("dt").text,
            row.select("dd.govuk-summary-list__value p").asScala.toList.map(_.text),
            row.select("dd.govuk-summary-list__actions a").asScala.toList.map(a => (a.text, a.attr("href")))
          )
        }

        rows mustBe List(
          (s"Proof of identity for $applicantFullName", List("applicant-passport.pdf"),
            List((s"Remove Proof of identity for $applicantFullName", routes.RemoveDocumentController.show("applicant-passport-ref").url))),
          (s"Identity evidence for $applicantFullName", Nil,
            List((s"Upload Identity evidence for $applicantFullName", routes.UploadAttachmentController.show("extraIdentityEvidence").url))),
          (s"Proof of identity for $transactorFullName", Nil,
            List((s"Upload Proof of identity for $transactorFullName", routes.UploadAttachmentController.show("primaryTransactorIdentityEvidence").url))),
          (s"Identity evidence for $transactorFullName", Nil,
            List((s"Upload Identity evidence for $transactorFullName", routes.UploadAttachmentController.show("extraTransactorIdentityEvidence").url)))
        )
      }
    }

    "everything is complete" must {
      "render an enabled Continue posting to the continue endpoint and no save button" in new Setup {
        enable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .attachmentsApi.getAttachments(List(VAT2))
          .attachmentsApi.getIncompleteAttachments(Nil)
          .upscanApi.fetchAllUpscanDetails(List(UpscanDetails(VAT2, "vat2-ref", None, Ready, uploadDetails("vat2.pdf"))))

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).get())
        res.status mustBe OK

        val doc = Jsoup.parse(res.body)
        doc.select("form").asScala.toList.map(_.attr("action")).filter(_.endsWith("summary-continue")) mustBe
          List(routes.DocumentUploadSummaryController.continue.url)
        doc.select("form[action$=summary-continue] button").asScala.toList.map(_.hasAttr("disabled")) mustBe List(false)
        doc.select("#save-and-continue").size mustBe 0
      }
    }

    "every identity document is uploaded" must {
      "give each Primary row a Remove link to its own record and each Extra row a Change link to its identity evidence page (R1, R2)" in new Setup {
        val transactorFullName = "Tara Transactor"
        enable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .attachmentsApi.getAttachments(List(IdentityEvidence, TransactorIdentityEvidence))
          .attachmentsApi.getIncompleteAttachments(Nil)
          .upscanApi.fetchAllUpscanDetails(List(
            UpscanDetails(attachmentType = PrimaryIdentityEvidence, reference = "applicant-primary-ref", fileStatus = Ready, uploadDetails = uploadDetails("applicant-primary.pdf")),
            UpscanDetails(attachmentType = ExtraIdentityEvidence, reference = "applicant-extra-ref-1", fileStatus = Ready, uploadDetails = uploadDetails("applicant-extra-1.pdf")),
            UpscanDetails(attachmentType = ExtraIdentityEvidence, reference = "applicant-extra-ref-2", fileStatus = Ready, uploadDetails = uploadDetails("applicant-extra-2.pdf")),
            UpscanDetails(attachmentType = PrimaryTransactorIdentityEvidence, reference = "transactor-primary-ref", fileStatus = Ready, uploadDetails = uploadDetails("transactor-primary.pdf")),
            UpscanDetails(attachmentType = ExtraTransactorIdentityEvidence, reference = "transactor-extra-ref-1", fileStatus = Ready, uploadDetails = uploadDetails("transactor-extra-1.pdf")),
            UpscanDetails(attachmentType = ExtraTransactorIdentityEvidence, reference = "transactor-extra-ref-2", fileStatus = Ready, uploadDetails = uploadDetails("transactor-extra-2.pdf"))
          ))
          .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))
          .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))
          .registrationApi.getSection[TransactorDetails](Some(validTransactorDetails.copy(
            personalDetails = validTransactorDetails.personalDetails.map(_.copy(firstName = "Tara", lastName = "Transactor"))
          )))

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).get())
        res.status mustBe OK

        val rows = Jsoup.parse(res.body).select("dl.govuk-summary-list > div.govuk-summary-list__row").asScala.toList.map { row =>
          (row.select("dt").text, row.select("dd.govuk-summary-list__actions a").asScala.toList.map(a => (a.text, a.attr("href"))))
        }

        rows mustBe List(
          (s"Proof of identity for $applicantFullName",
            List((s"Remove Proof of identity for $applicantFullName", routes.RemoveDocumentController.show("applicant-primary-ref").url))),
          (s"Identity evidence for $applicantFullName",
            List((s"Change Identity evidence for $applicantFullName", routes.UploadAttachmentController.show("extraIdentityEvidence").url))),
          (s"Proof of identity for $transactorFullName",
            List((s"Remove Proof of identity for $transactorFullName", routes.RemoveDocumentController.show("transactor-primary-ref").url))),
          (s"Identity evidence for $transactorFullName",
            List((s"Change Identity evidence for $transactorFullName", routes.UploadAttachmentController.show("extraTransactorIdentityEvidence").url)))
        )
      }
    }

    "the page is reached from a Check your answers Change link" must {
      "remember the registration so Continue can return there (C8)" in new Setup {
        enable(VrsNewAttachmentJourney)
        givenSingleCompleteDocument()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url + cyaSourceQuery).get())

        res.status mustBe OK
        flagIn(res) mustBe Some("1")
      }

      "keep a marker already in the session when the page is visited again without the source (C9)" in new Setup {
        enable(VrsNewAttachmentJourney)
        givenSingleCompleteDocument()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url)(cookieWithFlag("1")).get())

        res.status mustBe OK
        flagIn(res) mustBe Some("1")
      }

      "not write a marker for any other source, with or without a marker for another registration (C10)" in new Setup {
        enable(VrsNewAttachmentJourney)
        givenSingleCompleteDocument()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val noSource: WSResponse = await(buildClient(url).get())
        val otherSource: WSResponse = await(buildClient(url + "?source=other").get())
        val emptySource: WSResponse = await(buildClient(url + "?source=").get())

        List(noSource, otherSource, emptySource).map(res => (res.status, flagIn(res))) mustBe List((OK, None), (OK, None), (OK, None))
      }

      "redirect to the task list and write no marker when VrsNewAttachmentJourney is disabled (C10)" in new Setup {
        disable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url + cyaSourceQuery).get())

        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(controllers.routes.TaskListController.show.url)
        flagIn(res) mustBe None
        verify(0, getRequestedFor(urlPathMatching("/vatreg/1/(attachments|incomplete-attachments|upscan-file-details).*")))
      }
    }

    "an identity document is required but the applicant has no personal details" must {
      "redirect to the task list" in new Setup {
        enable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .attachmentsApi.getAttachments(List(IdentityEvidence))
          .attachmentsApi.getIncompleteAttachments(List(PrimaryIdentityEvidence, ExtraIdentityEvidence, ExtraIdentityEvidence))
          .upscanApi.fetchAllUpscanDetails(Nil)
          .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))
          .registrationApi.getSection[ApplicantDetails](None)

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).get())
        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(controllers.routes.TaskListController.show.url)
      }
    }

    "the uploads cannot be loaded" must {
      "return an error instead of an empty list" in new Setup {
        enable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .attachmentsApi.getAttachments(List(VAT2))
          .attachmentsApi.getIncompleteAttachments(List(VAT2))
          .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))
        stubFor(get(urlPathEqualTo("/vatreg/1/upscan-file-details")).willReturn(serverError()))

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        await(buildClient(url).get()).status mustBe INTERNAL_SERVER_ERROR
      }
    }

    "no documents are required" must {
      "render the page with no rows and an enabled Continue" in new Setup {
        enable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .attachmentsApi.getAttachments(Nil)
          .attachmentsApi.getIncompleteAttachments(Nil)
          .upscanApi.fetchAllUpscanDetails(Nil)
          .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).get())
        val doc = Jsoup.parse(res.body)

        res.status mustBe OK
        doc.select("dl.govuk-summary-list > div.govuk-summary-list__row").size mustBe 0
        doc.select("form[action$=summary-continue] button").asScala.toList.map(_.hasAttr("disabled")) mustBe List(false)
      }
    }
    "VrsNewAttachmentJourney is disabled (production value)" must {
      "redirect to the task list without loading attachments or uploads" in new Setup {
        given()
          .user.isAuthorised()
          .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).get())

        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(controllers.routes.TaskListController.show.url)
        verify(0, getRequestedFor(urlPathMatching("/vatreg/1/(attachments|incomplete-attachments|upscan-file-details).*")))
      }
    }
  }
}

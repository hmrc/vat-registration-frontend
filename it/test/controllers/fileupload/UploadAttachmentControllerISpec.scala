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

package controllers.fileupload

import com.github.tomakehurst.wiremock.client.WireMock._
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import itutil.ControllerISpec
import models.api._
import models.external.upscan.{Failed, FailureDetails, Ready, UploadDetails, UpscanDetails}
import models.{ApplicantDetails, TransactorDetails}
import org.jsoup.Jsoup
import play.api.http.HeaderNames
import play.api.libs.json.Format
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._
import support.SessionCookieBaker

import java.time.LocalDateTime
import scala.jdk.CollectionConverters._

class UploadAttachmentControllerISpec extends ControllerISpec {

  implicit val applicantDetailsFormat: Format[ApplicantDetails] = ApplicantDetails.apiFormat(UkCompany)

  val testReference = "testReference"
  val summaryUrl: String = routes.UploadSummaryController.show.url
  val initiatePath = "/upscan/v2/initiate"

  def urlFor(token: String): String = routes.UploadAttachmentController.show(token).url

  val returnFlag: String = CheckYourAnswersReturn.sessionKey
  val cyaSourceQuery = s"?${CheckYourAnswersReturn.query}"
  val cyaUrl: String = controllers.routes.SummaryController.show.url
  val continueUrl: String = routes.UploadAttachmentController.continue.url
  val applicantFullName = "testFirstName testLastName"
  val transactorFullName = "Tara Transactor"
  val anyAttachmentCallPath = "/vatreg/1/(attachments|incomplete-attachments|upscan-file-details).*"

  def cookieWithFlag(registrationId: String): (String, String) =
    HeaderNames.COOKIE -> SessionCookieBaker.cookieValue(SessionCookieBaker.cookieData() + (returnFlag -> registrationId))

  def flagIn(res: WSResponse): Option[String] =
    res.cookie("mdtp").map(SessionCookieBaker.getCookieData).flatMap(_.collectFirst { case (key, value) if key.endsWith(returnFlag) => value })

  def readyFile(attachmentType: AttachmentType, reference: String, fileName: String): UpscanDetails =
    UpscanDetails(
      attachmentType = attachmentType,
      reference = reference,
      fileStatus = Ready,
      uploadDetails = Some(UploadDetails(fileName, "application/pdf", LocalDateTime.of(2026, 1, 1, 0, 0), "checksum", 1))
    )

  def listedFiles(doc: org.jsoup.nodes.Document): List[(String, String, String, String)] =
    doc.select("#uploaded-files .govuk-summary-list__row").asScala.toList.map { row =>
      (
        row.select("dt").text,
        row.select("dd.govuk-summary-list__value").text.stripSuffix(" Uploaded"),
        row.select("strong.govuk-tag").text,
        row.select("dd.govuk-summary-list__actions a").attr("href")
      )
    }

  def removeUrl(reference: String): String = routes.RemoveDocumentController.show(reference).url

  val applicantFiles: List[UpscanDetails] = List(
    readyFile(ExtraIdentityEvidence, "applicant-extra-ref-1", "applicant-utility-bill.pdf"),
    readyFile(ExtraIdentityEvidence, "applicant-extra-ref-2", "applicant-bank-statement.pdf")
  )
  val transactorFiles: List[UpscanDetails] = List(
    readyFile(ExtraTransactorIdentityEvidence, "transactor-extra-ref-1", "transactor-lease.pdf"),
    readyFile(ExtraTransactorIdentityEvidence, "transactor-extra-ref-2", "transactor-visa.pdf")
  )

  def transactorDetailsNamedTara: TransactorDetails = validTransactorDetails.copy(
    personalDetails = validTransactorDetails.personalDetails.map(_.copy(firstName = "Tara", lastName = "Transactor"))
  )

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  private def givenBase(incomplete: List[AttachmentType], upscan: List[UpscanDetails] = Nil, stored: Option[AttachmentType] = None) = {
    val stubs = given()
      .user.isAuthorised()
      .audit.writesAudit()
      .audit.writesAuditMerged()
      .attachmentsApi.getIncompleteAttachments(incomplete)
      .upscanApi.fetchAllUpscanDetails(upscan)
      .upscanApi.upscanInitiate(testReference)
      .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))
    stored.fold(stubs)(stubs.upscanApi.storeUpscanReference(testReference, _))
  }

  private def verifyRedirectToSummaryWithoutUpscan(res: WSResponse): Unit = {
    res.status mustBe SEE_OTHER
    res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
    verify(0, postRequestedFor(urlPathEqualTo(initiatePath)))
  }

  s"GET ${urlFor("VAT2")}" must {
    "redirect to the summary without calling upscan when the requested type is not in the incomplete list" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT5L))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      verifyRedirectToSummaryWithoutUpscan(await(buildClient(urlFor("VAT2")).get()))
    }

    "redirect to the summary without calling upscan when the token is unknown" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      verifyRedirectToSummaryWithoutUpscan(await(buildClient(urlFor("notARealType")).get()))
    }

    "redirect to the summary without calling upscan when VrsNewAttachmentJourney is disabled" in new Setup {
      disable(VrsNewAttachmentJourney)
      givenBase(List(VAT2), stored = Some(VAT2))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      verifyRedirectToSummaryWithoutUpscan(await(buildClient(urlFor("VAT2")).get()))
    }

    "serve the requested type, not the head of the incomplete list" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2, VAT5L), stored = Some(VAT5L))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("VAT5L")).get())

      res.status mustBe OK
      Jsoup.parse(res.body).select("h1").text mustBe "Upload your VAT5L form"
      verify(1, postRequestedFor(urlPathEqualTo("/vatreg/1/upscan-reference"))
        .withRequestBody(equalToJson("""{"reference":"testReference","attachmentType":"VAT5L"}""")))
    }

    "show the hint of the requested type, not the hint of the head of the incomplete list" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(PrimaryIdentityEvidence, Attachment1614a), stored = Some(Attachment1614a))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("attachment1614a")).get())
      val inset = Jsoup.parse(res.body).select(".govuk-inset-text")

      res.status mustBe OK
      inset.text mustBe "Upload a completed VAT1614A form (opens in new tab)"
      inset.select("a").attr("href") mustBe "https://www.gov.uk/government/publications/vat-notification-of-an-option-to-tax-land-andor-buildings-vat1614a"
    }

    "put the upscan reference in the session so the uploading page can find it" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2), stored = Some(VAT2))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("VAT2")).get())

      res.status mustBe OK
      val sessionData: Map[String, String] = res.cookie("mdtp").map(SessionCookieBaker.getCookieData).getOrElse(Map.empty)
      sessionData.collect { case (key, value) if key.endsWith("reference") => value }.toList mustBe List(testReference)
    }

    "show the message for the errorCode upscan returned, and none when there is no errorCode" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2), stored = Some(VAT2))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val withError = Jsoup.parse(await(buildClient(urlFor("VAT2") + "?errorCode=EntityTooLarge").get()).body)
      val withoutError = Jsoup.parse(await(buildClient(urlFor("VAT2")).get()).body)

      (withError.select(".govuk-error-summary__list a").text, withError.select("#file-upload-1-error").text) mustBe
        ("The selected file must be smaller than 10MB", "Error: The selected file must be smaller than 10MB")
      (withoutError.select(".govuk-error-summary__list a").size, withoutError.select("#file-upload-1-error").size) mustBe ((0, 0))
    }

    "send a successful VAT5L upload into the VAT5L documents flow, and any other form to the standard uploading page" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2, VAT5L), stored = Some(VAT5L))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(urlFor("VAT5L")).get()).status mustBe OK

      verify(1, postRequestedFor(urlPathEqualTo(initiatePath))
        .withRequestBody(containing(routes.UploadingVat5LDocumentController.show.url + "\"")))
      verify(0, postRequestedFor(urlPathEqualTo(initiatePath))
        .withRequestBody(containing(routes.UploadingDocumentController.show.url + "\"")))
    }

    "send a successful VAT2 upload to the standard uploading page" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2, VAT5L), stored = Some(VAT2))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(urlFor("VAT2")).get()).status mustBe OK

      verify(1, postRequestedFor(urlPathEqualTo(initiatePath))
        .withRequestBody(containing(routes.UploadingDocumentController.show.url + "\"")))
      verify(0, postRequestedFor(urlPathEqualTo(initiatePath))
        .withRequestBody(containing(routes.UploadingVat5LDocumentController.show.url + "\"")))
    }

    "ask upscan to return to this same type's upload page on error" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2, VAT5L), stored = Some(VAT5L))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(urlFor("VAT5L")).get()).status mustBe OK

      verify(1, postRequestedFor(urlPathEqualTo(initiatePath))
        .withRequestBody(containing(urlFor("VAT5L"))))
      verify(0, postRequestedFor(urlPathEqualTo(initiatePath))
        .withRequestBody(containing(routes.UploadDocumentController.show.url + "\"")))
    }

    "show the '1 of 2' state for an extra identity document with one already uploaded and another document outstanding, with the applicant name" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(ExtraIdentityEvidence, VAT2), upscan = applicantFiles.take(1), stored = Some(ExtraIdentityEvidence))
        .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("extraIdentityEvidence")).get())
      val doc = Jsoup.parse(res.body)

      res.status mustBe OK
      doc.select("h1").text mustBe "Upload testFirstName testLastName’s identity evidence"
      doc.select("p[aria-live=polite] strong").text mustBe "1 of 2 files uploaded"
      listedFiles(doc) mustBe List(("applicant-utility-bill.pdf", "First item of evidence", "Uploaded", removeUrl("applicant-extra-ref-1")))
      doc.select("main label.govuk-label").text mustBe "Second item of evidence"
      doc.select("main input[type=file]").size mustBe 1
      verify(1, postRequestedFor(urlPathEqualTo(initiatePath)))
      verify(0, deleteRequestedFor(urlPathMatching("/vatreg/1/upscan-file-details/.*")))
    }

    "list only the Ready files of the requested identity type in the one-uploaded state, ignoring Failed, other-type and transactor records (I3)" in new Setup {
      enable(VrsNewAttachmentJourney)
      val failedExtra = UpscanDetails(ExtraIdentityEvidence, "failed-extra-ref", None, Failed, None, Some(FailureDetails(FailureDetails.unknownKey, "x")))
      givenBase(
        List(ExtraIdentityEvidence),
        upscan = List(
          failedExtra,
          readyFile(PrimaryIdentityEvidence, "applicant-primary-ref", "applicant-passport.pdf"),
          readyFile(ExtraTransactorIdentityEvidence, "transactor-extra-ref-1", "transactor-lease.pdf")
        ) ++ applicantFiles.take(1),
        stored = Some(ExtraIdentityEvidence)
      )
        .upscanApi.deleteUpscanDetails(reference = "failed-extra-ref")
        .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("extraIdentityEvidence")).get())
      val doc = Jsoup.parse(res.body)

      res.status mustBe OK
      listedFiles(doc) mustBe List(("applicant-utility-bill.pdf", "First item of evidence", "Uploaded", removeUrl("applicant-extra-ref-1")))
      val sessionData: Map[String, String] = res.cookie("mdtp").map(SessionCookieBaker.getCookieData).getOrElse(Map.empty)
      sessionData.collect { case (key, value) if key.endsWith("reference") => value }.toList mustBe List(testReference)
    }

    "show the uploaded state with both applicant files, no upload form and no upscan initiate when the applicant evidence is complete (I1)" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2), upscan = applicantFiles ++ transactorFiles)
        .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("extraIdentityEvidence")).get())
      val doc = Jsoup.parse(res.body)

      res.status mustBe OK
      doc.select("h1").text mustBe s"Upload $applicantFullName’s identity evidence"
      doc.select("p[aria-live=polite] strong").text mustBe "2 of 2 files uploaded"
      listedFiles(doc) mustBe List(
        ("applicant-utility-bill.pdf", "First item of evidence", "Uploaded", removeUrl("applicant-extra-ref-1")),
        ("applicant-bank-statement.pdf", "Second item of evidence", "Uploaded", removeUrl("applicant-extra-ref-2"))
      )
      doc.select("input[type=file]").size mustBe 0
      doc.select("form").asScala.toList.map(_.attr("action")) mustBe List(continueUrl)
      verify(0, postRequestedFor(urlPathEqualTo(initiatePath)))
      verify(0, postRequestedFor(urlPathEqualTo("/vatreg/1/upscan-reference")))
      verify(0, deleteRequestedFor(urlPathMatching("/vatreg/1/upscan-file-details/.*")))
    }

    "show the uploaded state with the transactor's name and only the transactor's files (I2)" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2), upscan = applicantFiles ++ transactorFiles)
        .registrationApi.getSection[TransactorDetails](Some(transactorDetailsNamedTara))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("extraTransactorIdentityEvidence")).get())
      val doc = Jsoup.parse(res.body)

      res.status mustBe OK
      doc.select("h1").text mustBe s"Upload $transactorFullName’s identity evidence"
      listedFiles(doc) mustBe List(
        ("transactor-lease.pdf", "First item of evidence", "Uploaded", removeUrl("transactor-extra-ref-1")),
        ("transactor-visa.pdf", "Second item of evidence", "Uploaded", removeUrl("transactor-extra-ref-2"))
      )
      verify(0, postRequestedFor(urlPathEqualTo(initiatePath)))
    }

    "redirect to the summary without calling upscan when the identity type is not outstanding and has no Ready file (I5)" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2), upscan = transactorFiles)
        .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("extraIdentityEvidence")).get())

      verifyRedirectToSummaryWithoutUpscan(res)
      flagIn(res) mustBe None
    }

    "redirect to the summary for a type other than the two Extra identity types that is not outstanding, whatever has been uploaded (I5)" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT5L), upscan = List(readyFile(PrimaryIdentityEvidence, "applicant-primary-ref", "applicant-passport.pdf")))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      verifyRedirectToSummaryWithoutUpscan(await(buildClient(urlFor("primaryIdentityEvidence")).get()))
    }

    "redirect to the summary, make no attachment or upscan call and write no marker when VrsNewAttachmentJourney is disabled and the source is given (I6)" in new Setup {
      disable(VrsNewAttachmentJourney)
      givenBase(List(VAT2), upscan = applicantFiles)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("extraIdentityEvidence") + cyaSourceQuery).get())

      verifyRedirectToSummaryWithoutUpscan(res)
      verify(0, getRequestedFor(urlPathMatching(anyAttachmentCallPath)))
      flagIn(res) mustBe None
    }

    "remember the registration when reached from Check your answers, in the uploaded state and in the partly uploaded state, and not otherwise (I7)" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2), upscan = applicantFiles, stored = Some(ExtraIdentityEvidence))
        .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val uploadedWithSource = await(buildClient(urlFor("extraIdentityEvidence") + cyaSourceQuery).get())
      val uploadedWithoutSource = await(buildClient(urlFor("extraIdentityEvidence")).get())
      val uploadedOtherSource = await(buildClient(urlFor("extraIdentityEvidence") + "?source=other").get())

      List(uploadedWithSource, uploadedWithoutSource, uploadedOtherSource).map(res => (res.status, flagIn(res))) mustBe
        List((OK, Some("1")), (OK, None), (OK, None))
    }

    "remember the registration when the partly uploaded state is reached from Check your answers (I7)" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(ExtraIdentityEvidence), upscan = applicantFiles.take(1), stored = Some(ExtraIdentityEvidence))
        .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val withSource = await(buildClient(urlFor("extraIdentityEvidence") + cyaSourceQuery).get())
      val withoutSource = await(buildClient(urlFor("extraIdentityEvidence")).get())

      List(withSource, withoutSource).map(res => (res.status, flagIn(res))) mustBe List((OK, Some("1")), (OK, None))
    }

    "return an error instead of a page when the uploads cannot be fetched in the uploaded state (I11)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .audit.writesAudit()
        .audit.writesAuditMerged()
        .attachmentsApi.getIncompleteAttachments(List(VAT2))
        .upscanApi.fetchAllUpscanDetailsFails(INTERNAL_SERVER_ERROR)
        .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))
        .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(urlFor("extraIdentityEvidence")).get()).status mustBe INTERNAL_SERVER_ERROR
    }

    "return an error instead of a page when the applicant's name cannot be fetched in the uploaded state (I11)" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2), upscan = applicantFiles)
        .registrationApi.getSectionFails[ApplicantDetails]()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(urlFor("extraIdentityEvidence")).get()).status mustBe INTERNAL_SERVER_ERROR
    }

    "use the transactor name for the extra transactor identity document" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(ExtraTransactorIdentityEvidence, ExtraTransactorIdentityEvidence), stored = Some(ExtraTransactorIdentityEvidence))
        .registrationApi.getSection[TransactorDetails](Some(validTransactorDetails.copy(
          personalDetails = validTransactorDetails.personalDetails.map(_.copy(firstName = "Tara", lastName = "Transactor"))
        )))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("extraTransactorIdentityEvidence")).get())
      val doc = Jsoup.parse(res.body)

      res.status mustBe OK
      doc.select("h1").text mustBe "Upload Tara Transactor’s identity evidence"
      doc.select("p[aria-live=polite] strong").text mustBe "0 of 2 files uploaded"
    }

    "show the proof of identity page with the applicant's name for the primary identity document, even when it is not the head of the incomplete list" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2, PrimaryIdentityEvidence), stored = Some(PrimaryIdentityEvidence))
        .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("primaryIdentityEvidence")).get())

      res.status mustBe OK
      Jsoup.parse(res.body).select("h1").text mustBe "Upload testFirstName testLastName’s proof of identity"
      verify(1, postRequestedFor(urlPathEqualTo("/vatreg/1/upscan-reference"))
        .withRequestBody(equalToJson("""{"reference":"testReference","attachmentType":"primaryIdentityEvidence"}""")))
    }

    "show the proof of identity page with the transactor's name for the primary transactor identity document" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(PrimaryTransactorIdentityEvidence), stored = Some(PrimaryTransactorIdentityEvidence))
        .registrationApi.getSection[TransactorDetails](Some(validTransactorDetails.copy(
          personalDetails = validTransactorDetails.personalDetails.map(_.copy(firstName = "Tara", lastName = "Transactor"))
        )))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("primaryTransactorIdentityEvidence")).get())

      res.status mustBe OK
      Jsoup.parse(res.body).select("h1").text mustBe "Upload Tara Transactor’s proof of identity"
    }

    "return an error instead of a page when upscan cannot be initiated" in new Setup {
      enable(VrsNewAttachmentJourney)
      givenBase(List(VAT2))
      stubFor(post(urlPathEqualTo(initiatePath)).willReturn(serverError()))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(urlFor("VAT2")).get()).status mustBe INTERNAL_SERVER_ERROR
    }

    "return an error instead of a page when a Failed record of the requested type cannot be deleted" in new Setup {
      enable(VrsNewAttachmentJourney)
      val failedVat2 = UpscanDetails(VAT2, "failed-vat2", None, Failed, None, Some(FailureDetails(FailureDetails.unknownKey, "x")))
      givenBase(List(VAT2), upscan = List(failedVat2), stored = Some(VAT2))
      stubFor(delete(urlPathEqualTo("/vatreg/1/upscan-file-details/failed-vat2")).willReturn(serverError()))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(urlFor("VAT2")).get()).status mustBe INTERNAL_SERVER_ERROR
      verify(0, postRequestedFor(urlPathEqualTo(initiatePath)))
    }

    "delete only the Failed records of the requested type" in new Setup {
      enable(VrsNewAttachmentJourney)
      val failedVat5L = UpscanDetails(VAT5L, "failed-vat5l", None, Failed, None, Some(FailureDetails(FailureDetails.unknownKey, "x")))
      val failedVat2 = UpscanDetails(VAT2, "failed-vat2", None, Failed, None, Some(FailureDetails(FailureDetails.unknownKey, "x")))
      val readyVat5L = UpscanDetails(VAT5L, "ready-vat5l", None, Ready, None, None)
      givenBase(List(VAT2, VAT5L), upscan = List(failedVat5L, failedVat2, readyVat5L), stored = Some(VAT5L))
        .upscanApi.deleteUpscanDetails(reference = "failed-vat5l")
        .upscanApi.deleteUpscanDetails(reference = "failed-vat2")
        .upscanApi.deleteUpscanDetails(reference = "ready-vat5l")
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(urlFor("VAT5L")).get()).status mustBe OK

      verify(1, deleteRequestedFor(urlPathEqualTo("/vatreg/1/upscan-file-details/failed-vat5l")))
      verify(0, deleteRequestedFor(urlPathEqualTo("/vatreg/1/upscan-file-details/failed-vat2")))
      verify(0, deleteRequestedFor(urlPathEqualTo("/vatreg/1/upscan-file-details/ready-vat5l")))
    }
  }

  s"POST $continueUrl" must {
    "return to Check your answers and clear the marker when the marker is for this registration and nothing is incomplete (I13)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .attachmentsApi.getIncompleteAttachments(Nil)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl)(cookieWithFlag("1")).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(cyaUrl)
      res.cookie("mdtp").isDefined mustBe true
      flagIn(res) mustBe None
    }

    "go to the upload summary without calling the attachments API when there is no marker (I14)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .attachmentsApi.getIncompleteAttachments(Nil)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl).post(""))
      val otherRegistration: WSResponse = await(buildClient(continueUrl)(cookieWithFlag("99")).post(""))

      List(res, otherRegistration).map(r => (r.status, r.header(HeaderNames.LOCATION))) mustBe
        List((SEE_OTHER, Some(summaryUrl)), (SEE_OTHER, Some(summaryUrl)))
      verify(0, getRequestedFor(urlPathMatching(anyAttachmentCallPath)))
    }

    "go to the upload summary and keep the marker when something is still incomplete (I15)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .attachmentsApi.getIncompleteAttachments(List(ExtraIdentityEvidence))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl)(cookieWithFlag("1")).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
      flagIn(res) mustBe Some("1")
    }

    "go to the upload summary, make no attachment call and keep the marker when VrsNewAttachmentJourney is disabled (I16)" in new Setup {
      disable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .attachmentsApi.getIncompleteAttachments(Nil)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl)(cookieWithFlag("1")).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
      flagIn(res) mustBe Some("1")
      verify(0, getRequestedFor(urlPathMatching(anyAttachmentCallPath)))
    }

    "return an error instead of redirecting when the incomplete attachments lookup fails (I17)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .attachmentsApi.getIncompleteAttachmentsFails(INTERNAL_SERVER_ERROR)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      await(buildClient(continueUrl)(cookieWithFlag("1")).post("")).status mustBe INTERNAL_SERVER_ERROR
    }
  }
}

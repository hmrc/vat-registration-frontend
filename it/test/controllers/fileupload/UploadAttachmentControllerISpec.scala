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
import models.external.upscan.{Failed, FailureDetails, Ready, UpscanDetails}
import models.{ApplicantDetails, TransactorDetails}
import org.jsoup.Jsoup
import play.api.http.HeaderNames
import play.api.libs.json.Format
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._
import support.SessionCookieBaker

class UploadAttachmentControllerISpec extends ControllerISpec {

  implicit val applicantDetailsFormat: Format[ApplicantDetails] = ApplicantDetails.apiFormat(UkCompany)

  val testReference = "testReference"
  val summaryUrl: String = routes.UploadSummaryController.show.url
  val initiatePath = "/upscan/v2/initiate"

  def urlFor(token: String): String = routes.UploadAttachmentController.show(token).url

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
      givenBase(List(ExtraIdentityEvidence, VAT2), stored = Some(ExtraIdentityEvidence))
        .registrationApi.getSection[ApplicantDetails](Some(validFullApplicantDetails))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(urlFor("extraIdentityEvidence")).get())
      val doc = Jsoup.parse(res.body)

      res.status mustBe OK
      doc.select("h1").text mustBe "Upload testFirstName testLastName’s identity evidence"
      doc.select("p[aria-live=polite] strong").text mustBe "1 of 2 files uploaded"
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
}

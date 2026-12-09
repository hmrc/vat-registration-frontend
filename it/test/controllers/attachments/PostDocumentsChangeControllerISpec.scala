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

import com.github.tomakehurst.wiremock.client.WireMock._
import com.github.tomakehurst.wiremock.verification.LoggedRequest
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import itutil.ControllerISpec
import models.ApiKey
import models.api._
import models.external.upscan.{Ready, UpscanDetails}
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import play.api.http.HeaderNames
import play.api.libs.json.Json
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._

import scala.jdk.CollectionConverters._

class PostDocumentsChangeControllerISpec extends ControllerISpec {

  val url = "/post-documents-change"
  val sourceQuery = "?source=check-your-answers"
  val attachmentsSectionUrl = s"/vatreg/registrations/1/sections/${ApiKey[Attachments]}"
  val upscanDetailsUrl = "/vatreg/1/upscan-file-details"
  val incompleteAttachmentsUrl = "/vatreg/1/incomplete-attachments"
  val summaryUrl: String = controllers.routes.SummaryController.show.url
  val uploadSummaryUrl: String = controllers.fileupload.routes.UploadSummaryController.show.url
  val postalConfirmationUrl: String = routes.PostalConfirmationController.show.url

  val uploadAttachments: Attachments = Attachments(Some(Upload))
  val postAttachments: Attachments = Attachments(Some(Post))
  val readyRecords: List[UpscanDetails] = List(UpscanDetails(VAT51, "ref", None, Ready, None))

  val para1 = "You have already uploaded all the documents we need for your VAT registration application."
  val para2 = "Choosing to post your documents now will delete all the documents you’ve uploaded."

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  def verifyPuts(count: Int): Unit = verify(count, putRequestedFor(urlPathEqualTo(attachmentsSectionUrl)))
  def verifyDeletes(count: Int): Unit = verify(count, deleteRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
  def verifyUpscanFetches(count: Int): Unit = verify(count, getRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
  def verifyIncompleteFetches(count: Int): Unit = verify(count, getRequestedFor(urlPathEqualTo(incompleteAttachmentsUrl)))
  def verifySectionReads(count: Int): Unit = verify(count, getRequestedFor(urlPathEqualTo(attachmentsSectionUrl)))
  def putMethods(): List[String] =
    findAll(putRequestedFor(urlPathEqualTo(attachmentsSectionUrl))).asScala.toList
      .map((r: LoggedRequest) => (Json.parse(r.getBodyAsString) \ "method").as[String])

  def paragraphs(doc: Document): List[String] = doc.select("main p").eachText().asScala.toList

  "GET /post-documents-change" must {
    "render the page with both paragraphs and a plain form action when records exist and nothing is incomplete (W1)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachments(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe OK
      val doc = Jsoup.parse(res.body)
      doc.title mustBe "Change to posting your documents - Register for VAT - GOV.UK"
      doc.select("h1").text mustBe "Posting your documents"
      paragraphs(doc) must contain allOf(para1, para2)
      doc.select("form").attr("action") mustBe "/register-for-vat/post-documents-change"
      doc.select("fieldset legend").text mustBe "Do you still want to change to posting your documents?"
      doc.select("label[for=value]").text mustBe "Yes"
      doc.select("label[for=value-no]").text mustBe "No, I want to stay with uploading"
      doc.select("input[value=true]").hasAttr("checked") mustBe false
      doc.select("input[value=false]").hasAttr("checked") mustBe false
      doc.select("button[type=submit]").text mustBe "Continue"
      verifySectionReads(0)
    }

    "render only the second paragraph when something is incomplete (W2)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachments(List(VAT2))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe OK
      val paras = paragraphs(Jsoup.parse(res.body))
      paras must contain(para2)
      paras must not contain para1
    }

    "carry the check your answers query in the form action when it is requested (W3)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachments(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url + sourceQuery).get())

      res.status mustBe OK
      Jsoup.parse(res.body).select("form").attr("action") mustBe s"/register-for-vat/post-documents-change$sourceQuery"
    }

    "redirect to postal confirmation without reading incomplete attachments when there are no records (W4)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List.empty)
        .attachmentsApi.getIncompleteAttachments(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(postalConfirmationUrl)
      verifyIncompleteFetches(0)
    }

    "render the page when the stored method is Upload (W5)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachments(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe OK
      verifySectionReads(0)
    }

    "render the page when the stored method is Post (W5)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(postAttachments))
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachments(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe OK
      verifySectionReads(0)
    }

    "render the page when the stored method is unset (W5)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(Attachments(None)))
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachments(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe OK
      verifySectionReads(0)
    }

    "redirect to check your answers and call nothing downstream when the switch is off (W6)" in new Setup {
      disable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachments(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
      verifyUpscanFetches(0)
      verifyIncompleteFetches(0)
      verifySectionReads(0)
    }

    "return 500 when the upscan lookup fails with a server error (W7)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().upscanApi.fetchAllUpscanDetailsFails(INTERNAL_SERVER_ERROR)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe INTERNAL_SERVER_ERROR
    }

    "return 500 when the upscan lookup returns 404 (W7)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().upscanApi.fetchAllUpscanDetailsFails(NOT_FOUND)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe INTERNAL_SERVER_ERROR
    }

    "return 500 when the incomplete attachments lookup fails with a server error (W8)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachmentsFails(INTERNAL_SERVER_ERROR)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe INTERNAL_SERVER_ERROR
    }

    "return 500 when the incomplete attachments lookup returns 404 (W8)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachmentsFails(NOT_FOUND)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe INTERNAL_SERVER_ERROR
    }
  }

  "POST /post-documents-change" must {
    "delete the uploads once, store Post once and redirect to the posting page when yes is chosen (W9)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.DocumentsPostController.show.url)
      verifyDeletes(1)
      putMethods() mustBe List(AttachmentMethod.map(Post))
    }

    "delete and store Post when yes is chosen and the stored method is unset (W10)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .registrationApi.getSection[Attachments](Some(Attachments(None)))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.DocumentsPostController.show.url)
      verifyDeletes(1)
      verifyPuts(1)
    }

    "delete and store Post when yes is chosen and the stored method is Post (W10)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .registrationApi.getSection[Attachments](Some(postAttachments))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.DocumentsPostController.show.url)
      verifyDeletes(1)
      verifyPuts(1)
    }

    "return to the upload summary without changing anything when no is chosen without a source (W11)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(readyRecords)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "false")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(uploadSummaryUrl)
      verifyPuts(0)
      verifyDeletes(0)
    }

    "return to check your answers without changing anything when no is chosen with the source query (W12)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(readyRecords)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url + sourceQuery).post(Map("value" -> "false")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
      verifyPuts(0)
      verifyDeletes(0)
    }

    "return 400 with the error and both paragraphs when no answer is given and nothing is incomplete (W13)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachments(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map.empty[String, String]))

      res.status mustBe BAD_REQUEST
      val doc = Jsoup.parse(res.body)
      doc.title mustBe "Error: Change to posting your documents - Register for VAT - GOV.UK"
      doc.select(".govuk-error-summary__list a[href=#value]").text mustBe "Select yes if you still want to change to posting your documents"
      doc.select("#value-error").text mustBe "Error: Select yes if you still want to change to posting your documents"
      paragraphs(doc) must contain allOf(para1, para2)
      verifyPuts(0)
      verifyDeletes(0)
    }

    "return 400 with only the second paragraph when no answer is given and something is incomplete (W13)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachments(List(VAT2))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map.empty[String, String]))

      res.status mustBe BAD_REQUEST
      val paras = paragraphs(Jsoup.parse(res.body))
      paras must contain(para2)
      paras must not contain para1
      verifyPuts(0)
      verifyDeletes(0)
    }

    "keep the check your answers query in the form action of the 400 page (W13)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachments(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url + sourceQuery).post(Map.empty[String, String]))

      res.status mustBe BAD_REQUEST
      Jsoup.parse(res.body).select("form").attr("action") mustBe s"/register-for-vat/post-documents-change$sourceQuery"
    }

    "return 400 when the answer is not a boolean (W14)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachments(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "maybe")))

      res.status mustBe BAD_REQUEST
      Jsoup.parse(res.body).select("#value-error").text mustBe "Error: Select yes if you still want to change to posting your documents"
      verifyPuts(0)
      verifyDeletes(0)
    }

    "return 500 and store nothing when deleting the uploads fails with a server error (W15)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachmentsFails(INTERNAL_SERVER_ERROR)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyPuts(0)
    }

    "return 500 and store nothing when deleting the uploads returns 404 (W15)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachmentsFails(NOT_FOUND)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyPuts(0)
    }

    "return 500, not a redirect, when storing Post fails after the delete succeeded (W16)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .registrationApi.replaceSectionFails[Attachments]()
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyDeletes(1)
    }

    "redirect to postal confirmation and do nothing when yes is chosen and there are no records (W17)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List.empty)
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(postalConfirmationUrl)
      verifyPuts(0)
      verifyDeletes(0)
    }

    "redirect to check your answers and call nothing downstream when the switch is off (W18)" in new Setup {
      disable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
      verifyUpscanFetches(0)
      verifySectionReads(0)
      verifyPuts(0)
      verifyDeletes(0)
    }

    "return 500 and do nothing when the upscan lookup fails (W19)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetailsFails(INTERNAL_SERVER_ERROR)
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyPuts(0)
      verifyDeletes(0)
    }

    "return 500 when the incomplete attachments lookup fails while rendering the error page (W20)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(readyRecords)
        .attachmentsApi.getIncompleteAttachmentsFails(INTERNAL_SERVER_ERROR)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map.empty[String, String]))

      res.status mustBe INTERNAL_SERVER_ERROR
    }
  }
}

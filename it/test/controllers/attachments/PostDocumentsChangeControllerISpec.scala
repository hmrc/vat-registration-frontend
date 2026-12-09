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
import org.jsoup.Jsoup
import play.api.http.HeaderNames
import play.api.libs.json.Json
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._

import scala.jdk.CollectionConverters._

class PostDocumentsChangeControllerISpec extends ControllerISpec {

  val url = "/post-documents-change"
  val attachmentsSectionUrl = s"/vatreg/registrations/1/sections/${ApiKey[Attachments]}"
  val upscanDetailsUrl = "/vatreg/1/upscan-file-details"
  val summaryUrl: String = controllers.routes.SummaryController.show.url

  val uploadAttachments: Attachments = Attachments(Some(Upload))
  val postAttachments: Attachments = Attachments(Some(Post))

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  def verifyNoAttachmentSectionWrite(): Unit = verify(0, putRequestedFor(urlPathEqualTo(attachmentsSectionUrl)))
  def verifyNoUpscanDelete(): Unit = verify(0, deleteRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
  def verifyNoAttachmentSectionRead(): Unit = verify(0, getRequestedFor(urlPathEqualTo(attachmentsSectionUrl)))


  "GET /post-documents-change" must {
    "render the page with unchecked radios when the switch is on and the method is Upload (B1)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().registrationApi.getSection[Attachments](Some(uploadAttachments))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe OK
      val doc = Jsoup.parse(res.body)
      doc.title mustBe "Change to posting your documents - Register for VAT - GOV.UK"
      doc.select("h1").text mustBe "Posting your documents"
      doc.select("main p").eachText().asScala.toList must contain allOf(
        "You have already uploaded all the documents we need for your VAT registration application.",
        "Choosing to post your documents now will delete all the documents you’ve uploaded."
      )
      doc.select("fieldset legend").text mustBe "Do you still want to change to posting your documents?"
      doc.select("label[for=value]").text mustBe "Yes"
      doc.select("label[for=value-no]").text mustBe "No, I want to stay with uploading"
      doc.select("input[value=true]").hasAttr("checked") mustBe false
      doc.select("input[value=false]").hasAttr("checked") mustBe false
      doc.select("button[type=submit]").text mustBe "Continue"
    }

    "redirect to check your answers and not read attachments when the switch is off (B2)" in new Setup {
      disable(VrsNewAttachmentJourney)
      given().user.isAuthorised().registrationApi.getSection[Attachments](Some(uploadAttachments))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
      verifyNoAttachmentSectionRead()
    }

    "redirect to check your answers when the method is Post (B3)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().registrationApi.getSection[Attachments](Some(postAttachments))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
    }

    "redirect to check your answers when the section is missing (B4)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().registrationApi.getSection[Attachments](None)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
    }

    "redirect to check your answers when the method is unset (B4)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().registrationApi.getSection[Attachments](Some(Attachments(None)))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
    }

    "return 500 when reading the attachments section fails (B5)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().registrationApi.getSectionFails[Attachments]()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe INTERNAL_SERVER_ERROR
    }
  }

  "POST /post-documents-change" must {
    "delete the uploads, then store Post, then redirect to the posting page when yes is chosen (B6)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.DocumentsPostController.show.url)
      verify(1, deleteRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
      val puts: List[LoggedRequest] = findAll(putRequestedFor(urlPathEqualTo(attachmentsSectionUrl))).asScala.toList
      puts.map(r => (Json.parse(r.getBodyAsString) \ "method").as[String]) mustBe List(AttachmentMethod.map(Post))
    }

    "return to check your answers without changing anything when no is chosen (B7)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().registrationApi.getSection[Attachments](Some(uploadAttachments))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "false")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
      verifyNoAttachmentSectionWrite()
      verifyNoUpscanDelete()
    }

    "return 400 with the error when no answer is given (B8)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().registrationApi.getSection[Attachments](Some(uploadAttachments))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map.empty[String, String]))

      res.status mustBe BAD_REQUEST
      val doc = Jsoup.parse(res.body)
      doc.title mustBe "Error: Change to posting your documents - Register for VAT - GOV.UK"
      doc.select(".govuk-error-summary__list a[href=#value]").text mustBe "Select yes if you still want to change to posting your documents"
      doc.select("#value-error").text mustBe "Error: Select yes if you still want to change to posting your documents"
      verifyNoAttachmentSectionWrite()
      verifyNoUpscanDelete()
    }

    "return 400 when the answer is not a boolean (B9)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().registrationApi.getSection[Attachments](Some(uploadAttachments))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "maybe")))

      res.status mustBe BAD_REQUEST
      Jsoup.parse(res.body).select("#value-error").text mustBe "Error: Select yes if you still want to change to posting your documents"
      verifyNoAttachmentSectionWrite()
      verifyNoUpscanDelete()
    }

    "return 500 and not store anything when deleting the uploads fails with a server error (B10)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachmentsFails(INTERNAL_SERVER_ERROR)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyNoAttachmentSectionWrite()
    }

    "return 500 and not store anything when deleting the uploads returns 404 (B10)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachmentsFails(NOT_FOUND)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyNoAttachmentSectionWrite()
    }

    "return 500, not a redirect, when storing Post fails after the delete succeeded (B11)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .registrationApi.replaceSectionFails[Attachments]()
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe INTERNAL_SERVER_ERROR
      verify(1, deleteRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
    }

    "redirect to check your answers and do nothing when the switch is off (B13)" in new Setup {
      disable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(uploadAttachments))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
      verifyNoAttachmentSectionRead()
      verifyNoAttachmentSectionWrite()
      verifyNoUpscanDelete()
    }

    "redirect to check your answers and do nothing when the method is Post (B14)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(postAttachments))
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
      verifyNoAttachmentSectionWrite()
      verifyNoUpscanDelete()
    }

    "redirect to check your answers and do nothing when the section is missing (B15)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSection[Attachments](None)
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(summaryUrl)
      verifyNoAttachmentSectionWrite()
      verifyNoUpscanDelete()
    }

    "return 500 and do nothing when reading the section fails (B16)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .registrationApi.getSectionFails[Attachments]()
        .registrationApi.replaceSectionWithoutCheckingData(postAttachments)
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyNoAttachmentSectionWrite()
      verifyNoUpscanDelete()
    }
  }
}

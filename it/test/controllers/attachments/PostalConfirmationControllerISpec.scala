/*
 * Copyright 2024 HM Revenue & Customs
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
import models.external.upscan.{InProgress, Ready, UpscanDetails}
import org.jsoup.Jsoup
import play.api.http.HeaderNames
import play.api.libs.json.Json
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._

import scala.jdk.CollectionConverters._

class PostalConfirmationControllerISpec extends ControllerISpec {

  val url = "/postal-confirmation"
  val attachmentsSectionUrl = s"/vatreg/registrations/1/sections/${ApiKey[Attachments]}"
  val upscanDetailsUrl = "/vatreg/1/upscan-file-details"
  val taskListUrl: String = controllers.routes.TaskListController.show.url
  val warningPageUrl: String = routes.PostDocumentsChangeController.show.url
  val records: List[UpscanDetails] = List(UpscanDetails(VAT51, "ref", None, Ready, None))

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  def verifyPuts(count: Int): Unit = verify(count, putRequestedFor(urlPathEqualTo(attachmentsSectionUrl)))
  def verifyDeletes(count: Int): Unit = verify(count, deleteRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
  def verifyUpscanFetches(count: Int): Unit = verify(count, getRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
  def verifySectionReads(count: Int): Unit = verify(count, getRequestedFor(urlPathEqualTo(attachmentsSectionUrl)))
  def putMethods(): List[String] =
    findAll(putRequestedFor(urlPathEqualTo(attachmentsSectionUrl))).asScala.toList
      .map((r: LoggedRequest) => (Json.parse(r.getBodyAsString) \ "method").as[String])

  "GET /register-for-vat/postal-confirmation" must {
    "render the page with a blank form when the new journey is on and there are no records (P1)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe OK
      Jsoup.parse(res.body).select("input[value=true]").hasAttr("checked") mustBe false
      Jsoup.parse(res.body).select("input[value=false]").hasAttr("checked") mustBe false
      verifyUpscanFetches(1)
    }

    "redirect to the warning page when there are records (P2)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(records)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(warningPageUrl)
    }

    "redirect to the warning page when the only record is in progress (P2)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(List(UpscanDetails(VAT51, "ref", None, InProgress, None)))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(warningPageUrl)
    }

    "redirect to the task list without calling upscan when the new journey is off (P3)" in new Setup {
      disable(VrsNewAttachmentJourney)
      given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(taskListUrl)
      verifyUpscanFetches(0)
    }

    "return 500 when the upscan lookup fails (P4)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().upscanApi.fetchAllUpscanDetailsFails(INTERNAL_SERVER_ERROR)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe INTERNAL_SERVER_ERROR
    }
  }

  "POST /register-for-vat/postal-confirmation" must {
    "delete the uploads once, store Post and redirect to the post documents page when yes is chosen (P5)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List.empty)
        .registrationApi.getSection[Attachments](Some(Attachments(None)))
        .registrationApi.replaceSectionWithoutCheckingData(Attachments(Some(Post)))
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.DocumentsPostController.show.url)
      verifyDeletes(1)
      putMethods() mustBe List(AttachmentMethod.map(Post))
    }

    "store Upload and redirect to the upload summary without deleting when no is chosen (P6)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List.empty)
        .registrationApi.getSection[Attachments](Some(Attachments(None)))
        .registrationApi.replaceSectionWithoutCheckingData(Attachments(Some(Upload)))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "false")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(controllers.fileupload.routes.UploadSummaryController.show.url)
      putMethods() mustBe List(AttachmentMethod.map(Upload))
      verifyDeletes(0)
    }

    "return 400 and call nothing when no answer is given (P7)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(List.empty)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map.empty[String, String]))

      res.status mustBe BAD_REQUEST
      verifyPuts(0)
      verifyDeletes(0)
    }

    "redirect to the warning page and change nothing when yes is chosen and there are records (P8)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(records)
        .registrationApi.replaceSectionWithoutCheckingData(Attachments(Some(Post)))
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(warningPageUrl)
      verifyPuts(0)
      verifyDeletes(0)
    }

    "redirect to the warning page and store nothing when no is chosen and there are records (P9)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(records)
        .registrationApi.replaceSectionWithoutCheckingData(Attachments(Some(Upload)))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "false")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(warningPageUrl)
      verifyPuts(0)
    }

    "return 500 and store nothing when deleting the uploads fails (P10)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List.empty)
        .registrationApi.getSection[Attachments](Some(Attachments(None)))
        .registrationApi.replaceSectionWithoutCheckingData(Attachments(Some(Post)))
        .upscanApi.deleteAttachmentsFails(INTERNAL_SERVER_ERROR)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyPuts(0)
    }

    "return 500, not a redirect, when storing Post fails after the delete succeeded (P11)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List.empty)
        .registrationApi.getSection[Attachments](Some(Attachments(None)))
        .registrationApi.replaceSectionFails[Attachments]()
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyDeletes(1)
    }

    "return 500, not a redirect, when storing Upload fails after no is chosen (P12)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List.empty)
        .registrationApi.getSection[Attachments](Some(Attachments(None)))
        .registrationApi.replaceSectionFails[Attachments]()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "false")))

      res.status mustBe INTERNAL_SERVER_ERROR
    }

    "redirect to the task list and call nothing downstream when yes is chosen with the new journey off (P13)" in new Setup {
      disable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List.empty)
        .registrationApi.getSection[Attachments](Some(Attachments(None)))
        .registrationApi.replaceSectionWithoutCheckingData(Attachments(Some(Post)))
        .upscanApi.deleteAttachments()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(taskListUrl)
      verifyUpscanFetches(0)
      verifySectionReads(0)
      verifyPuts(0)
      verifyDeletes(0)
    }

    "redirect to the task list and call nothing downstream when no is chosen with the new journey off (P13)" in new Setup {
      disable(VrsNewAttachmentJourney)
      given().user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List.empty)
        .registrationApi.getSection[Attachments](Some(Attachments(None)))
        .registrationApi.replaceSectionWithoutCheckingData(Attachments(Some(Upload)))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(url).post(Map("value" -> "false")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(taskListUrl)
      verifyUpscanFetches(0)
      verifySectionReads(0)
      verifyPuts(0)
      verifyDeletes(0)
    }
  }

}

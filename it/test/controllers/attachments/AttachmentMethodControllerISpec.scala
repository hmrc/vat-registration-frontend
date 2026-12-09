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
import models.external.upscan.{Failed, InProgress, Ready, UpscanDetails}
import org.jsoup.Jsoup
import play.api.http.HeaderNames
import play.api.libs.json.Json
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._

import scala.jdk.CollectionConverters._

class AttachmentMethodControllerISpec extends ControllerISpec {

  val url = "/attachment-method"
  val fullAttachmentList: Attachments = Attachments(Some(Post))
  val attachmentsSectionUrl = s"/vatreg/registrations/1/sections/${ApiKey[Attachments]}"
  val upscanDetailsUrl = "/vatreg/1/upscan-file-details"

  def verifyPuts(count: Int): Unit = verify(count, putRequestedFor(urlPathEqualTo(attachmentsSectionUrl)))
  def verifyDeletes(count: Int): Unit = verify(count, deleteRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
  def verifyUpscanFetches(count: Int): Unit = verify(count, getRequestedFor(urlPathEqualTo(upscanDetailsUrl)))
  def putMethods(): List[String] =
    findAll(putRequestedFor(urlPathEqualTo(attachmentsSectionUrl))).asScala.toList
      .map((r: LoggedRequest) => (Json.parse(r.getBodyAsString) \ "method").as[String])

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  "GET /register-for-vat/attachment-method" when {
    "the backend contains no attachment information" must {
      "return OK and render the page with a blank form" in new Setup {
        given()
          .user.isAuthorised()

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).get())

        res.status mustBe OK
        Jsoup.parse(res.body).select("input[value=2]").hasAttr("checked") mustBe false
        Jsoup.parse(res.body).select("input[value=3]").hasAttr("checked") mustBe false
      }
    }
    "the backend contains Post as the attachment method" must {
      "return OK and render the page with the Post option selected" in new Setup {
        given()
          .user.isAuthorised()
          .registrationApi.getSection[Attachments](Some(fullAttachmentList))

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).get())

        res.status mustBe OK
        Jsoup.parse(res.body).select("input[value=2]").hasAttr("checked") mustBe false
        Jsoup.parse(res.body).select("input[value=3]").hasAttr("checked") mustBe true
      }
    }
    "the backend contains Upload as the attachment method" must {
      "return OK and render the page with the Upload option selected" in new Setup {
        given()
          .user.isAuthorised()
          .registrationApi.getSection[Attachments](Some(fullAttachmentList.copy(method = Some(Upload))))

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).get())

        res.status mustBe OK
        Jsoup.parse(res.body).select("input[value=2]").hasAttr("checked") mustBe true
        Jsoup.parse(res.body).select("input[value=3]").hasAttr("checked") mustBe false
      }
    }
  }

  "POST /register-for-vat/attachment-method" when {
    "the new journey is on and Post is selected" must {
      "redirect to postal confirmation and store nothing when there are no upscan records (M1)" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(List())
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(Map("value" -> "3")))

        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(routes.PostalConfirmationController.show.url)
        verifyPuts(0)
        verifyDeletes(0)
        verifyUpscanFetches(1)
      }

      "redirect to the warning page and store nothing when a record is in progress (M2)" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(List(UpscanDetails(VAT51, "ref", None, InProgress, None)))
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(Map("value" -> "3")))

        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(routes.PostDocumentsChangeController.show.url)
        verifyPuts(0)
        verifyDeletes(0)
      }

      "redirect to the warning page and store nothing when a record is ready (M3)" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(List(UpscanDetails(VAT51, "ref", None, Ready, None)))
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(Map("value" -> "3")))

        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(routes.PostDocumentsChangeController.show.url)
        verifyPuts(0)
        verifyDeletes(0)
      }

      "redirect to the warning page and store nothing when a record has failed (M4)" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(List(UpscanDetails(VAT51, "ref", None, Failed, None)))
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(Map("value" -> "3")))

        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(routes.PostDocumentsChangeController.show.url)
        verifyPuts(0)
        verifyDeletes(0)
      }

      "redirect to the warning page and store nothing when records are of mixed status (M5)" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised().upscanApi.fetchAllUpscanDetails(List(
          UpscanDetails(VAT51, "ref1", None, InProgress, None),
          UpscanDetails(VAT51, "ref2", None, Ready, None),
          UpscanDetails(VAT51, "ref3", None, Failed, None)
        ))
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(Map("value" -> "3")))

        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(routes.PostDocumentsChangeController.show.url)
        verifyPuts(0)
        verifyDeletes(0)
      }

      "return 500 and store nothing when the upscan lookup fails (M6)" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised().upscanApi.fetchAllUpscanDetailsFails(INTERNAL_SERVER_ERROR)
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(Map("value" -> "3")))

        res.status mustBe INTERNAL_SERVER_ERROR
        verifyPuts(0)
      }
    }

    "the new journey is on and Upload is selected" must {
      "store Upload once, delete nothing and redirect to the upload summary (M7)" in new Setup {
        enable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .registrationApi.replaceSection[Attachments](Attachments(Some(Upload)))
          .upscanApi.deleteAttachments()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(Map("value" -> "2")))

        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(controllers.fileupload.routes.UploadSummaryController.show.url)
        verifyPuts(1)
        putMethods() mustBe List(AttachmentMethod.map(Upload))
        verifyDeletes(0)
        verifyUpscanFetches(0)
      }

      "return 500 when storing Upload fails (M8)" in new Setup {
        enable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .registrationApi.getSection[Attachments](Some(Attachments(None)))
          .registrationApi.replaceSectionFails[Attachments]()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(Map("value" -> "2")))

        res.status mustBe INTERNAL_SERVER_ERROR
      }
    }

    "the new journey is off" must {
      "store Post once and redirect to the post documents page without calling upscan (M9)" in new Setup {
        disable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .registrationApi.replaceSection[Attachments](Attachments(Some(Post)))
          .upscanApi.fetchAllUpscanDetails(List(UpscanDetails(VAT51, "ref", None, InProgress, None)))
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(Map("value" -> "3")))

        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(routes.DocumentsPostController.show.url)
        verifyPuts(1)
        putMethods() mustBe List(AttachmentMethod.map(Post))
        verifyUpscanFetches(0)
        verifyDeletes(0)
      }

      "store Upload once, delete the uploads once and redirect to the old upload page (M10)" in new Setup {
        disable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .registrationApi.replaceSection[Attachments](Attachments(Some(Upload)))
          .upscanApi.deleteAttachments()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(Map("value" -> "2")))

        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(controllers.fileupload.routes.UploadDocumentController.show.url)
        verifyPuts(1)
        putMethods() mustBe List(AttachmentMethod.map(Upload))
        verifyDeletes(1)
        verifyUpscanFetches(0)
      }

      "return 500 when storing Post fails (M11)" in new Setup {
        disable(VrsNewAttachmentJourney)
        given()
          .user.isAuthorised()
          .registrationApi.getSection[Attachments](Some(Attachments(None)))
          .registrationApi.replaceSectionFails[Attachments]()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(Map("value" -> "3")))

        res.status mustBe INTERNAL_SERVER_ERROR
        verifyUpscanFetches(0)
      }
    }

    "nothing is selected" must {
      "return BAD_REQUEST and call nothing with the new journey on (M12)" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(""))

        res.status mustBe BAD_REQUEST
        verifyPuts(0)
        verifyUpscanFetches(0)
      }

      "return BAD_REQUEST and call nothing with the new journey off (M12)" in new Setup {
        disable(VrsNewAttachmentJourney)
        given().user.isAuthorised()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(url).post(""))

        res.status mustBe BAD_REQUEST
        verifyPuts(0)
        verifyUpscanFetches(0)
      }
    }
  }

  "GET /register-for-vat/post-documents-error" must {
    "return NOT_FOUND because the route no longer exists (E1)" in new Setup {
      given().user.isAuthorised()
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient("/post-documents-error").get())

      res.status mustBe NOT_FOUND
    }
  }

}

/*
 * Copyright 2022 HM Revenue & Customs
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

import com.github.tomakehurst.wiremock.client.WireMock
import com.github.tomakehurst.wiremock.client.WireMock.{containing, deleteRequestedFor, getRequestedFor, matchingJsonPath, postRequestedFor, urlMatching, urlPathEqualTo, verify}
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import itutil.ControllerISpec
import models.api._
import models.external.upscan.{Ready, UpscanDetails}
import org.jsoup.Jsoup
import play.api.http.HeaderNames
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._

import scala.concurrent.Future

class VAT1614HUploadControllerISpec extends ControllerISpec {

  override def beforeEach(): Unit = {
    super.beforeEach()
    enable(VrsNewAttachmentJourney)
  }

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  val url: String = routes.VAT1614HUploadController.show.url

  val testReference = "testReference"

  private def verifyNoDeletesOrListFetch(): Unit = {
    verify(0, deleteRequestedFor(urlMatching("/vatreg/.*")))
    verify(0, getRequestedFor(urlPathEqualTo(s"/vatreg/$testRegId/upscan-file-details")))
  }

  s"GET $url" must {
    "return an OK when the user tries to upload a 1614H form" in new Setup {
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()
        .upscanApi.upscanInitiate(testReference)
        .upscanApi.storeUpscanReference(testReference, Attachment1614h)
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload), Some(false), Some(true), None)))

      val response: Future[WSResponse] = buildClient(url).get()

      whenReady(response) { res =>
        res.status mustBe OK
        verify(postRequestedFor(urlPathEqualTo("/upscan/v2/initiate"))
          .withRequestBody(matchingJsonPath("$.errorRedirect", containing(url))))
        verify(postRequestedFor(urlPathEqualTo("/upscan/v2/initiate"))
          .withRequestBody(matchingJsonPath("$.successRedirect", containing(routes.UploadingVat5LDocumentController.show.url))))
        verify(1, postRequestedFor(urlPathEqualTo("/upscan/v2/initiate")))
        verify(1, postRequestedFor(urlPathEqualTo(s"/vatreg/$testRegId/upscan-reference")))
        verifyNoDeletesOrListFetch()
      }
    }

    "not delete the existing upload when the page is reloaded" in new Setup {
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()
        .upscanApi.upscanInitiate(testReference)
        .upscanApi.storeUpscanReference(testReference, Attachment1614h)
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload), Some(false), Some(true), None)))

      val response: Future[WSResponse] = buildClient(url).get()

      whenReady(response) { res =>
        res.status mustBe OK
        verifyNoDeletesOrListFetch()
        verify(1, postRequestedFor(urlPathEqualTo("/upscan/v2/initiate")))
      }
    }

    Seq(
      "EntityTooLarge" -> "The selected file must be smaller than 10MB",
      "InvalidFileType" -> "The selected file must be a JPG, BMP, PNG, PDF, DOC, DOCX, XLS, XLSX, GIF or TXT",
      "Quarantine" -> "The selected file contains a virus",
      "Unknown" -> "The selected file could not be uploaded"
    ).foreach { case (errorCode, errorText) =>
      s"return an OK showing the error when the errorCode is $errorCode" in new Setup {
        insertCurrentProfileIntoDb(currentProfile, sessionString)
        given()
          .user.isAuthorised()
          .upscanApi.upscanInitiate(testReference)
          .upscanApi.storeUpscanReference(testReference, Attachment1614h)
          .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload), Some(false), Some(true), None)))

        val response: Future[WSResponse] = buildClient(s"$url?errorCode=$errorCode").get()

        whenReady(response) { res =>
          res.status mustBe OK
          Jsoup.parse(res.body).select(".govuk-error-summary__list").text mustBe errorText
        }
      }
    }

    "redirect to the attachment method page when no attachment method has been chosen" in new Setup {
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(Attachments(supplyVat1614a = Some(false), supplyVat1614h = Some(true))))

      val response: Future[WSResponse] = buildClient(url).get()

      whenReady(response) { res =>
        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(controllers.attachments.routes.AttachmentMethodController.show.url)
      }
    }

    "redirect to the attachment method page when there is no attachments section" in new Setup {
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()
        .registrationApi.getSection[Attachments](None)

      val response: Future[WSResponse] = buildClient(url).get()

      whenReady(response) { res =>
        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(controllers.attachments.routes.AttachmentMethodController.show.url)
      }
    }

    "redirect to uploaded VAT5L documents page when the user answered no to the 1614H question" in new Setup {
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload), Some(false), Some(false), None)))

      val response: Future[WSResponse] = buildClient(url).get()

      whenReady(response) { res =>
        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(routes.UploadedVat5LDocumentsController.show.url)
      }
    }

    "redirect to uploaded VAT5L documents page when the user hasn't answered the 1614H question" in new Setup {
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload), None, None, None)))

      val response: Future[WSResponse] = buildClient(url).get()

      whenReady(response) { res =>
        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(routes.UploadedVat5LDocumentsController.show.url)
      }
    }
  }

  "when VrsNewAttachmentJourney is disabled" must {
    "redirect GET to the task list without calling /vatreg or /upscan" in new Setup {
      disable(VrsNewAttachmentJourney)
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()

      val res: WSResponse = await(buildClient(url).get())

      res.status mustBe SEE_OTHER
      res.header("Location") mustBe Some(controllers.routes.TaskListController.show.url)
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/vatreg/.*")))
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/upscan/.*")))
    }
  }
}

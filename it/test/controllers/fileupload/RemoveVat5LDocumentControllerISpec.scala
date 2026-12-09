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

package controllers.fileupload

import com.github.tomakehurst.wiremock.client.WireMock
import com.github.tomakehurst.wiremock.client.WireMock.{delete, get, notFound, serverError, stubFor, urlPathEqualTo}
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import itutil.ControllerISpec
import models.api.{Attachment1614a, Attachment1614h, LandPropertyOtherDocs, PrimaryIdentityEvidence, VAT5L}
import models.external.upscan.{Ready, UploadDetails, UpscanDetails}
import play.api.http.HeaderNames
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._

import java.time.LocalDateTime
import scala.concurrent.Future

class RemoveVat5LDocumentControllerISpec extends ControllerISpec {

  override def beforeEach(): Unit = {
    super.beforeEach()
    enable(VrsNewAttachmentJourney)
  }

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  val testReference = "test-reference"

  def removeDocumentUrl(reference: String): String = routes.RemoveVat5LDocumentController.submit(reference).url

  val testUpscanDetails: UpscanDetails = UpscanDetails(
    attachmentType = LandPropertyOtherDocs,
    reference = testReference,
    fileStatus = Ready,
    uploadDetails = Some(UploadDetails("test-file", "image/gif", LocalDateTime.now(), "checksum", 100))
  )

  val listUrl: String = routes.UploadedVat5LDocumentsController.show.url
  val upscanDetailsPath = s"/vatreg/$testRegId/upscan-file-details/$testReference"

  private def givenAuthorised(): Unit = {
    given()
      .audit.writesAudit()
      .audit.writesAuditMerged()
      .user.isAuthorised()
  }

  private def givenLookupReturns(upscanDetails: UpscanDetails): Unit = {
    given().upscanApi.fetchUpscanFileDetails(upscanDetails, reference = testReference)
  }

  private def verifyDeletes(count: Int): Unit =
    WireMock.verify(WireMock.exactly(count), WireMock.deleteRequestedFor(urlPathEqualTo(upscanDetailsPath)))

  s"GET ${removeDocumentUrl(testReference)}" must {
    "return OK" in new Setup {
      given()
        .audit.writesAudit()
        .audit.writesAuditMerged()
        .user.isAuthorised()
        .upscanApi.fetchUpscanFileDetails(testUpscanDetails, reference = testReference)

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val response: Future[WSResponse] = buildClient(removeDocumentUrl(testReference)).get()

      whenReady(response) { res =>
        res.status mustBe OK
        verifyDeletes(0)
      }
    }

    "redirect to the uploaded VAT5L documents page when document is missing" in new Setup {
      given()
        .audit.writesAudit()
        .audit.writesAuditMerged()
        .user.isAuthorised()
      stubFor(get(urlPathEqualTo(upscanDetailsPath)).willReturn(notFound()))

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val response: Future[WSResponse] = buildClient(removeDocumentUrl(testReference)).get()

      whenReady(response) { res =>
        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(routes.UploadedVat5LDocumentsController.show.url)
      }
    }
  }

  s"POST ${removeDocumentUrl(testReference)}" must {
    "return a redirect to uploaded VAT5L documents page when user chooses 'Yes' and has been successfully removed" in new Setup {
      given()
        .audit.writesAudit()
        .audit.writesAuditMerged()
        .user.isAuthorised()
        .upscanApi.deleteUpscanDetails()
        .upscanApi.fetchUpscanFileDetails(testUpscanDetails, reference = testReference)

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val response: Future[WSResponse] = buildClient(removeDocumentUrl(testReference)).post(Map("value" -> Seq("true")))

      whenReady(response) { res =>
        verifyDeletes(1)
        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(routes.UploadedVat5LDocumentsController.show.url)
      }
    }
  }

  "return a redirect to uploaded VAT5L documents page when user chooses 'No'" in new Setup {
    given()
      .audit.writesAudit()
      .audit.writesAuditMerged()
      .user.isAuthorised()
      .upscanApi.fetchUpscanFileDetails(testUpscanDetails, reference = testReference)

    insertCurrentProfileIntoDb(currentProfile, sessionString)

    val response: Future[WSResponse] = buildClient(removeDocumentUrl(testReference)).post(Map("value" -> Seq("false")))

    whenReady(response) { res =>
      verifyDeletes(0)
      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.UploadedVat5LDocumentsController.show.url)
    }
  }

  "return BAD_REQUEST if none of the option is selected" in new Setup {
    given()
      .audit.writesAudit()
      .audit.writesAuditMerged()
      .user.isAuthorised()
      .upscanApi.fetchUpscanFileDetails(testUpscanDetails, reference = testReference)

    insertCurrentProfileIntoDb(currentProfile, sessionString)

    val response: Future[WSResponse] = buildClient(removeDocumentUrl(testReference)).post(Map("value" -> Seq("")))

    whenReady(response) { res =>
      verifyDeletes(0)
      res.status mustBe BAD_REQUEST
    }
  }

  "when the document cannot be removed from this page" must {
    "return INTERNAL_SERVER_ERROR on GET when the lookup fails with a server error" in new Setup {
      givenAuthorised()
      stubFor(get(urlPathEqualTo(upscanDetailsPath)).willReturn(serverError()))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).get())

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyDeletes(0)
    }

    "redirect to the list on GET when the document is of a type this page does not remove" in new Setup {
      givenAuthorised()
      givenLookupReturns(testUpscanDetails.copy(attachmentType = PrimaryIdentityEvidence))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(listUrl)
      verifyDeletes(0)
    }

    "redirect to the list on GET when the document has no file details" in new Setup {
      givenAuthorised()
      givenLookupReturns(testUpscanDetails.copy(uploadDetails = None))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(listUrl)
      verifyDeletes(0)
    }

    "redirect to the list on POST when the reference is stale and the lookup returns not found" in new Setup {
      givenAuthorised()
      stubFor(get(urlPathEqualTo(upscanDetailsPath)).willReturn(notFound()))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).post(Map("value" -> Seq("true"))))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(listUrl)
      verifyDeletes(0)
    }

    "return INTERNAL_SERVER_ERROR on POST when the lookup fails with a server error" in new Setup {
      givenAuthorised()
      stubFor(get(urlPathEqualTo(upscanDetailsPath)).willReturn(serverError()))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).post(Map("value" -> Seq("true"))))

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyDeletes(0)
    }

    "return BAD_REQUEST on POST when the value is not recognised" in new Setup {
      givenAuthorised()
      givenLookupReturns(testUpscanDetails)
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).post(Map("value" -> Seq("maybe"))))

      res.status mustBe BAD_REQUEST
      verifyDeletes(0)
    }

    "redirect to the list without deleting on POST when the document is of a type this page does not remove" in new Setup {
      givenAuthorised()
      givenLookupReturns(testUpscanDetails.copy(attachmentType = PrimaryIdentityEvidence))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).post(Map("value" -> Seq("true"))))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(listUrl)
      verifyDeletes(0)
    }

    "redirect to the list without deleting on POST when the document has no file details" in new Setup {
      givenAuthorised()
      givenLookupReturns(testUpscanDetails.copy(uploadDetails = None))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).post(Map("value" -> Seq("true"))))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(listUrl)
      verifyDeletes(0)
    }

    "return INTERNAL_SERVER_ERROR on POST when the delete fails with a server error" in new Setup {
      givenAuthorised()
      givenLookupReturns(testUpscanDetails)
      stubFor(delete(urlPathEqualTo(upscanDetailsPath)).willReturn(serverError()))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).post(Map("value" -> Seq("true"))))

      res.status mustBe INTERNAL_SERVER_ERROR
      verifyDeletes(1)
    }

    Seq(VAT5L, LandPropertyOtherDocs, Attachment1614a, Attachment1614h).foreach { attachmentType =>
      s"show the remove page on GET for a $attachmentType document" in new Setup {
        givenAuthorised()
        givenLookupReturns(testUpscanDetails.copy(attachmentType = attachmentType))
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).get())

        res.status mustBe OK
        verifyDeletes(0)
      }
    }
  }

  "when VrsNewAttachmentJourney is disabled" must {
    "redirect GET to the task list without calling /vatreg or /upscan" in new Setup {
      disable(VrsNewAttachmentJourney)
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()

      val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).get())

      res.status mustBe SEE_OTHER
      res.header("Location") mustBe Some(controllers.routes.TaskListController.show.url)
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/vatreg/.*")))
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/upscan/.*")))
    }

    "redirect POST to the task list without calling /vatreg or /upscan" in new Setup {
      disable(VrsNewAttachmentJourney)
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()

      val res: WSResponse = await(buildClient(removeDocumentUrl(testReference)).post(Map("value" -> Seq("true"))))

      res.status mustBe SEE_OTHER
      res.header("Location") mustBe Some(controllers.routes.TaskListController.show.url)
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/vatreg/.*")))
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/upscan/.*")))
    }
  }
}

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
import com.github.tomakehurst.wiremock.client.WireMock.{deleteRequestedFor, get, getRequestedFor, serverError, stubFor, urlMatching, urlPathEqualTo, delete, verify}
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import itutil.ControllerISpec
import models.api._
import models.external.upscan._
import play.api.http.HeaderNames
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._

import java.time.LocalDateTime

class UploadingVat5LDocumentControllerISpec extends ControllerISpec {

  override def beforeEach(): Unit = {
    super.beforeEach()
    enable(VrsNewAttachmentJourney)
  }

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  val testReference = "test-reference"
  val showUrl: String = routes.UploadingVat5LDocumentController.show.url
  val pollUrl: String = routes.UploadingVat5LDocumentController.poll(testReference).url
  val submitUrl: String = routes.UploadingVat5LDocumentController.submit(testReference).url

  def testUpscanDetails(fileStatus: FileStatus): UpscanDetails = UpscanDetails(
    attachmentType = PrimaryIdentityEvidence,
    reference = testReference,
    fileStatus = fileStatus,
    uploadDetails = Some(UploadDetails("test-file", "image/gif", LocalDateTime.now(), "checksum", 100))
  )

  s"GET $showUrl" must {
    "return an Ok response when Upscan document reference present the session" in {
      given()
        .user.isAuthorised()
        .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))
        .upscanApi.fetchUpscanFileDetails(testUpscanDetails(Ready), reference = testReference)

      val res = buildClient(path = showUrl, reference = Some(testReference)).get()

      whenReady(res) { result =>
        result.status mustBe OK
      }
    }
    "return an Exception when Upscan document reference is not present the session" in {
      given()
        .user.isAuthorised()
        .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))

      val res = buildClient(path = showUrl, reference = None).get()

      whenReady(res) { result =>
        result.status mustBe INTERNAL_SERVER_ERROR
      }
    }
  }

  s"GET $pollUrl" must {
    "return an Ok response with status in the body" in {
      given()
        .user.isAuthorised()
        .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))
        .upscanApi.fetchUpscanFileDetails(testUpscanDetails(Ready), reference = testReference)

      val res = buildClient(path = pollUrl, reference = Some(testReference)).get()

      whenReady(res) { result =>
        result.status mustBe OK
        result.body mustBe "{\"status\":\"READY\"}"
      }
    }

    "return an Ok response with status and failure reason, if any, in the body" in {
      val detailsWithFailureReason = testUpscanDetails(Ready).copy(failureDetails = Some(FailureDetails(FailureDetails.rejectedKey, "")))
      given()
        .user.isAuthorised()
        .registrationApi.getSection[EligibilitySubmissionData](Some(testEligibilitySubmissionData))
        .upscanApi.fetchUpscanFileDetails(detailsWithFailureReason, reference = testReference)

      val res = buildClient(path = pollUrl, reference = Some(testReference)).get()

      whenReady(res) { result =>
        result.status mustBe OK
        result.body mustBe "{\"status\":\"READY\",\"reason\":\"REJECTED\"}"
      }
    }
  }

  private def upscanDetailsPath(reference: String): String = s"/vatreg/$testRegId/upscan-file-details/$reference"
  private val upscanListPath = s"/vatreg/$testRegId/upscan-file-details"

  private def verifyDeletes(reference: String, count: Int): Unit =
    verify(count, deleteRequestedFor(urlPathEqualTo(upscanDetailsPath(reference))))

  private def verifyNoDeletes(): Unit =
    verify(0, deleteRequestedFor(urlMatching("/vatreg/.*")))

  private def verifyListFetches(count: Int): Unit =
    verify(count, getRequestedFor(urlPathEqualTo(upscanListPath)))

  private def detailsFor(attachmentType: AttachmentType, fileStatus: FileStatus, reference: String): UpscanDetails =
    testUpscanDetails(fileStatus).copy(attachmentType = attachmentType, reference = reference)

  s"POST $submitUrl" when {
    "the upload is Ready" must {
      "redirect to the Supporting Documents page for a VAT5L upload without cleaning up other uploads" in {
        given()
          .user.isAuthorised()
          .upscanApi.fetchUpscanFileDetails(detailsFor(VAT5L, Ready, testReference), reference = testReference)

        val res = buildClient(submitUrl).post("")

        whenReady(res) { result =>
          result.status mustBe SEE_OTHER
          result.header(HeaderNames.LOCATION) mustBe Some(routes.SupportingDocumentsController.show.url)
          verifyListFetches(0)
          verifyNoDeletes()
        }
      }

      "redirect to the uploaded supporting documents page for a LandPropertyOtherDocs upload without cleaning up other uploads" in {
        given()
          .user.isAuthorised()
          .upscanApi.fetchUpscanFileDetails(detailsFor(LandPropertyOtherDocs, Ready, testReference), reference = testReference)

        val res = buildClient(submitUrl).post("")

        whenReady(res) { result =>
          result.status mustBe SEE_OTHER
          result.header(HeaderNames.LOCATION) mustBe Some(routes.UploadedSupportingDocumentsController.show.url)
          verifyListFetches(0)
          verifyNoDeletes()
        }
      }

      Seq(
        (Attachment1614a, Attachment1614h, routes.VAT1614HController.show.url),
        (Attachment1614h, Attachment1614a, routes.UploadedVat5LDocumentsController.show.url)
      ).foreach { case (attachmentType, otherFormType, nextPage) =>
        s"redirect to $nextPage for the first $attachmentType upload without deleting anything" in {
          given()
            .user.isAuthorised()
            .upscanApi.fetchUpscanFileDetails(detailsFor(attachmentType, Ready, testReference), reference = testReference)
            .upscanApi.fetchAllUpscanDetails(List(detailsFor(attachmentType, Ready, testReference), detailsFor(otherFormType, Ready, "other-form")))

          val res = buildClient(submitUrl).post("")

          whenReady(res) { result =>
            result.status mustBe SEE_OTHER
            result.header(HeaderNames.LOCATION) mustBe Some(nextPage)
            verifyListFetches(1)
            verifyNoDeletes()
          }
        }

        s"delete every other $attachmentType upload whatever its status, and nothing else, when a replacement upload is Ready" in {
          given()
            .user.isAuthorised()
            .upscanApi.fetchUpscanFileDetails(detailsFor(attachmentType, Ready, testReference), reference = testReference)
            .upscanApi.fetchAllUpscanDetails(List(
              detailsFor(attachmentType, Ready, testReference),
              detailsFor(attachmentType, Ready, "old-ready"),
              detailsFor(attachmentType, InProgress, "old-in-progress"),
              detailsFor(attachmentType, Failed, "old-failed"),
              detailsFor(otherFormType, Ready, "other-form"),
              detailsFor(VAT5L, Ready, "other-vat5l")
            ))
            .upscanApi.deleteUpscanDetails(testRegId, "old-ready")
            .upscanApi.deleteUpscanDetails(testRegId, "old-in-progress")
            .upscanApi.deleteUpscanDetails(testRegId, "old-failed")

          val res = buildClient(submitUrl).post("")

          whenReady(res) { result =>
            result.status mustBe SEE_OTHER
            result.header(HeaderNames.LOCATION) mustBe Some(nextPage)
            verifyListFetches(1)
            verifyDeletes("old-ready", 1)
            verifyDeletes("old-in-progress", 1)
            verifyDeletes("old-failed", 1)
            verifyDeletes(testReference, 0)
            verifyDeletes("other-form", 0)
            verifyDeletes("other-vat5l", 0)
          }
        }

        s"return INTERNAL_SERVER_ERROR for a Ready $attachmentType upload when the list of uploads cannot be fetched" in {
          given()
            .user.isAuthorised()
            .upscanApi.fetchUpscanFileDetails(detailsFor(attachmentType, Ready, testReference), reference = testReference)
          stubFor(get(urlPathEqualTo(upscanListPath)).willReturn(serverError()))

          val res = buildClient(submitUrl).post("")

          whenReady(res) { result =>
            result.status mustBe INTERNAL_SERVER_ERROR
            verifyNoDeletes()
          }
        }

        s"return INTERNAL_SERVER_ERROR for a Ready $attachmentType upload when deleting an old upload fails" in {
          given()
            .user.isAuthorised()
            .upscanApi.fetchUpscanFileDetails(detailsFor(attachmentType, Ready, testReference), reference = testReference)
            .upscanApi.fetchAllUpscanDetails(List(detailsFor(attachmentType, Ready, testReference), detailsFor(attachmentType, Ready, "old-ready")))
          stubFor(delete(urlPathEqualTo(upscanDetailsPath("old-ready"))).willReturn(serverError()))

          val res = buildClient(submitUrl).post("")

          whenReady(res) { result =>
            result.status mustBe INTERNAL_SERVER_ERROR
            verifyDeletes("old-ready", 1)
            verifyDeletes(testReference, 0)
          }
        }
      }
    }

    "the upload is InProgress" must {
      "redirect to the same page without deleting anything" in {
        given()
          .user.isAuthorised()
          .upscanApi.fetchUpscanFileDetails(testUpscanDetails(InProgress), reference = testReference)

        val res = buildClient(submitUrl).post("")

        whenReady(res) { result =>
          result.status mustBe SEE_OTHER
          result.header(HeaderNames.LOCATION) mustBe Some(routes.UploadingVat5LDocumentController.show.url)
          verifyNoDeletes()
        }
      }
    }

    "the upload is Failed" must {
      val uploadPages = Seq(
        VAT5L -> routes.UploadDocumentController.show.url,
        Attachment1614a -> routes.VAT1614AUploadController.show.url,
        Attachment1614h -> routes.VAT1614HUploadController.show.url,
        LandPropertyOtherDocs -> routes.SupportingDocumentUploadController.show.url
      )
      val failureReasons = Seq(
        FailureDetails.rejectedKey -> "InvalidFileType",
        FailureDetails.quarantineKey -> "Quarantine",
        FailureDetails.unknownKey -> "Unknown"
      )

      for {
        (attachmentType, uploadPage) <- uploadPages
        (failureReason, errorCode) <- failureReasons
      } {
        s"delete the failed $attachmentType upload and return to its own upload page with the $errorCode error when the failure reason is $failureReason" in {
          given()
            .user.isAuthorised()
            .upscanApi.fetchUpscanFileDetails(
              detailsFor(attachmentType, Failed, testReference).copy(failureDetails = Some(FailureDetails(failureReason, ""))),
              reference = testReference
            )
            .upscanApi.deleteUpscanDetails(testRegId, testReference)

          val res = buildClient(submitUrl).post("")

          whenReady(res) { result =>
            result.status mustBe SEE_OTHER
            result.header(HeaderNames.LOCATION) mustBe Some(s"$uploadPage?errorCode=$errorCode")
            verifyDeletes(testReference, 1)
          }
        }
      }

      "delete the failed upload and return to its upload page with the Unknown error when there are no failure details" in {
        given()
          .user.isAuthorised()
          .upscanApi.fetchUpscanFileDetails(detailsFor(Attachment1614a, Failed, testReference), reference = testReference)
          .upscanApi.deleteUpscanDetails(testRegId, testReference)

        val res = buildClient(submitUrl).post("")

        whenReady(res) { result =>
          result.status mustBe SEE_OTHER
          result.header(HeaderNames.LOCATION) mustBe Some(s"${routes.VAT1614AUploadController.show.url}?errorCode=Unknown")
          verifyDeletes(testReference, 1)
        }
      }

      "delete the failed upload and return to the generic upload document page for any other attachment type" in {
        given()
          .user.isAuthorised()
          .upscanApi.fetchUpscanFileDetails(
            testUpscanDetails(Failed).copy(failureDetails = Some(FailureDetails(FailureDetails.rejectedKey, ""))),
            reference = testReference
          )
          .upscanApi.deleteUpscanDetails(testRegId, testReference)

        val res = buildClient(submitUrl).post("")

        whenReady(res) { result =>
          result.status mustBe SEE_OTHER
          result.header(HeaderNames.LOCATION) mustBe Some(s"${routes.UploadDocumentController.show.url}?errorCode=InvalidFileType")
          verifyDeletes(testReference, 1)
        }
      }

      "return INTERNAL_SERVER_ERROR when deleting the failed upload fails" in {
        given()
          .user.isAuthorised()
          .upscanApi.fetchUpscanFileDetails(detailsFor(Attachment1614a, Failed, testReference), reference = testReference)
        stubFor(delete(urlPathEqualTo(upscanDetailsPath(testReference))).willReturn(serverError()))

        val res = buildClient(submitUrl).post("")

        whenReady(res) { result =>
          result.status mustBe INTERNAL_SERVER_ERROR
          verifyDeletes(testReference, 1)
        }
      }
    }

    "the upload cannot be fetched" must {
      "return INTERNAL_SERVER_ERROR without deleting anything" in {
        given()
          .user.isAuthorised()
        stubFor(get(urlPathEqualTo(upscanDetailsPath(testReference))).willReturn(serverError()))

        val res = buildClient(submitUrl).post("")

        whenReady(res) { result =>
          result.status mustBe INTERNAL_SERVER_ERROR
          verifyNoDeletes()
        }
      }
    }
  }

  "when VrsNewAttachmentJourney is disabled" must {
    "redirect show GET to the task list without calling /vatreg or /upscan" in new Setup {
      disable(VrsNewAttachmentJourney)
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()

      val res: WSResponse = await(buildClient(path = showUrl, reference = Some(testReference)).get())

      res.status mustBe SEE_OTHER
      res.header("Location") mustBe Some(controllers.routes.TaskListController.show.url)
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/vatreg/.*")))
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/upscan/.*")))
    }

    "redirect poll GET to the task list without calling /vatreg or /upscan" in new Setup {
      disable(VrsNewAttachmentJourney)
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()

      val res: WSResponse = await(buildClient(path = pollUrl, reference = Some(testReference)).get())

      res.status mustBe SEE_OTHER
      res.header("Location") mustBe Some(controllers.routes.TaskListController.show.url)
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/vatreg/.*")))
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/upscan/.*")))
    }

    "redirect submit POST to the task list without calling /vatreg or /upscan" in new Setup {
      disable(VrsNewAttachmentJourney)
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()

      val res: WSResponse = await(buildClient(submitUrl).post(""))

      res.status mustBe SEE_OTHER
      res.header("Location") mustBe Some(controllers.routes.TaskListController.show.url)
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/vatreg/.*")))
      WireMock.verify(0, WireMock.anyRequestedFor(WireMock.urlMatching("/upscan/.*")))
    }
  }
}

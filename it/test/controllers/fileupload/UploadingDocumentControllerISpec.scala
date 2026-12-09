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

import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import itutil.ControllerISpec
import models.api._
import models.external.upscan._
import play.api.http.HeaderNames
import play.api.test.Helpers._

import java.time.LocalDateTime

class UploadingDocumentControllerISpec extends ControllerISpec {

  val testReference = "test-reference"
  val showUrl: String = routes.UploadingDocumentController.show.url
  val pollUrl: String = routes.UploadingDocumentController.poll(testReference).url
  val submitUrl: String = routes.UploadingDocumentController.submit(testReference).url

  def testUpscanDetails(fileStatus: FileStatus): UpscanDetails = UpscanDetails(
    attachmentType = PrimaryIdentityEvidence,
    reference = testReference,
    fileStatus = fileStatus,
    uploadDetails = Some(UploadDetails("test-file", "image/gif", LocalDateTime.now(), "checksum", 100))
  )

  def failedUpload(attachmentType: AttachmentType, reason: String): UpscanDetails = UpscanDetails(
    attachmentType = attachmentType,
    reference = testReference,
    fileStatus = Failed,
    failureDetails = Some(FailureDetails(reason, "failed"))
  )

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  private def locationAfterSubmit(details: UpscanDetails): Option[String] = {
    given()
      .user.isAuthorised()
      .upscanApi.fetchUpscanFileDetails(details, reference = testReference)

    await(buildClient(submitUrl).post("")).header(HeaderNames.LOCATION)
  }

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

  s"POST $submitUrl" when {
    "redirect to the Summary page when upload file status is Ready" in {
      given()
        .user.isAuthorised()
        .upscanApi.fetchUpscanFileDetails(testUpscanDetails(Ready), reference = testReference)

      val res = buildClient(submitUrl).post("")

      whenReady(res) { result =>
        result.status mustBe SEE_OTHER
        result.header(HeaderNames.LOCATION) mustBe Some(routes.DocumentUploadSummaryController.show.url)
      }
    }
    "redirect to the same page when upload file status is InProgress" in {
      given()
        .user.isAuthorised()
        .upscanApi.fetchUpscanFileDetails(testUpscanDetails(InProgress), reference = testReference)

      val res = buildClient(submitUrl).post("")

      whenReady(res) { result =>
        result.status mustBe SEE_OTHER
        result.header(HeaderNames.LOCATION) mustBe Some(routes.UploadingDocumentController.show.url)
      }
    }
    "redirect to problem with file page when upload file status is Failed" in {
      given()
        .user.isAuthorised()
        .upscanApi.fetchUpscanFileDetails(testUpscanDetails(Failed), reference = testReference)

      val res = buildClient(submitUrl).post("")

      whenReady(res) { result =>
        result.status mustBe SEE_OTHER
        result.header(HeaderNames.LOCATION) mustBe Some(routes.DocumentUploadErrorController.show.url)
      }
    }
    "redirect to invalid file type page when upload file status is Failed and failure reason is Rejected" in {
      given()
        .user.isAuthorised()
        .upscanApi.fetchUpscanFileDetails(
        testUpscanDetails(Failed).copy(failureDetails = Some(FailureDetails(FailureDetails.rejectedKey, ""))),
        reference = testReference
      )

      val res = buildClient(submitUrl).post("")

      whenReady(res) { result =>
        result.status mustBe SEE_OTHER
        result.header(HeaderNames.LOCATION) mustBe Some(routes.DocumentUploadTypeErrorController.show.url)
      }
    }
  }

  s"POST $submitUrl with VrsNewAttachmentJourney enabled" must {
    "redirect a Ready mandatory document to the new upload summary" in {
      enable(VrsNewAttachmentJourney)
      locationAfterSubmit(testUpscanDetails(Ready).copy(attachmentType = VAT2)) mustBe Some(routes.UploadSummaryController.show.url)
    }

    "redirect a Ready identity evidence document to the new upload summary" in {
      enable(VrsNewAttachmentJourney)
      locationAfterSubmit(testUpscanDetails(Ready)) mustBe Some(routes.UploadSummaryController.show.url)
    }

    Seq[AttachmentType](ExtraIdentityEvidence, ExtraTransactorIdentityEvidence).foreach { attachmentType =>
      s"send a Ready $attachmentType document through the summary redirect, which decides whether another file is needed" in {
        enable(VrsNewAttachmentJourney)
        locationAfterSubmit(testUpscanDetails(Ready).copy(attachmentType = attachmentType)) mustBe Some(routes.DocumentUploadSummaryController.show.url)
      }
    }

    Seq[AttachmentType](Attachment1614a, Attachment1614h, LandPropertyOtherDocs).foreach { attachmentType =>
      s"keep a Ready $attachmentType document on the old summary (option to tax flow)" in {
        enable(VrsNewAttachmentJourney)
        locationAfterSubmit(testUpscanDetails(Ready).copy(attachmentType = attachmentType)) mustBe Some(routes.DocumentUploadSummaryController.show.url)
      }
    }

    Seq(FailureDetails.rejectedKey, FailureDetails.quarantineKey, FailureDetails.unknownKey).foreach { reason =>
      s"send a Failed ($reason) mandatory document back to the new upload summary" in {
        enable(VrsNewAttachmentJourney)
        locationAfterSubmit(failedUpload(VAT5L, reason)) mustBe Some(routes.UploadSummaryController.show.url)
      }
    }

    "leave a rejected option to tax document on the existing file type error page" in {
      enable(VrsNewAttachmentJourney)
      locationAfterSubmit(failedUpload(Attachment1614a, FailureDetails.rejectedKey)) mustBe Some(routes.DocumentUploadTypeErrorController.show.url)
    }

    "leave any other Failed option to tax document on the existing error page" in {
      enable(VrsNewAttachmentJourney)
      locationAfterSubmit(failedUpload(LandPropertyOtherDocs, FailureDetails.unknownKey)) mustBe Some(routes.DocumentUploadErrorController.show.url)
    }

    "leave an InProgress upload on the uploading page" in {
      enable(VrsNewAttachmentJourney)
      locationAfterSubmit(testUpscanDetails(InProgress)) mustBe Some(routes.UploadingDocumentController.show.url)
    }
  }

  s"POST $submitUrl with VrsNewAttachmentJourney disabled" must {
    "leave a rejected mandatory document on the existing file type error page" in {
      disable(VrsNewAttachmentJourney)
      locationAfterSubmit(failedUpload(VAT5L, FailureDetails.rejectedKey)) mustBe Some(routes.DocumentUploadTypeErrorController.show.url)
    }

    "leave any other Failed mandatory document on the existing error page" in {
      disable(VrsNewAttachmentJourney)
      locationAfterSubmit(failedUpload(VAT5L, FailureDetails.quarantineKey)) mustBe Some(routes.DocumentUploadErrorController.show.url)
    }

    "redirect a Ready mandatory document to the old summary" in {
      disable(VrsNewAttachmentJourney)
      locationAfterSubmit(testUpscanDetails(Ready).copy(attachmentType = VAT2)) mustBe Some(routes.DocumentUploadSummaryController.show.url)
    }
  }
}

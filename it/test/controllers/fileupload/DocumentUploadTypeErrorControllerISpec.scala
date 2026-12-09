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

import com.github.tomakehurst.wiremock.client.WireMock.{get, getRequestedFor, serverError, stubFor, urlPathEqualTo, verify}
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import itutil.ControllerISpec
import models.api.{Attachment1614a, AttachmentType, VAT5L}
import models.external.upscan.{Failed, FailureDetails, FileStatus, InProgress, UpscanDetails}
import play.api.http.HeaderNames
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._

class DocumentUploadTypeErrorControllerISpec extends ControllerISpec {

  val pageUrl: String = routes.DocumentUploadTypeErrorController.show.url
  val testReference = "test-reference"
  val upscanDetailsPath = s"/vatreg/1/upscan-file-details/$testReference"
  val uploadSummaryUrl: String = routes.UploadSummaryController.show.url

  def upload(attachmentType: AttachmentType, fileStatus: FileStatus): UpscanDetails = UpscanDetails(
    attachmentType = attachmentType,
    reference = testReference,
    fileStatus = fileStatus,
    failureDetails = Some(FailureDetails(FailureDetails.unknownKey, "failed")).filter(_ => fileStatus == Failed)
  )

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  private def getPage(reference: Option[String]): WSResponse =
    await(buildClient(pageUrl, reference = reference).get())

  s"GET $pageUrl" when {
    "VrsNewAttachmentJourney is disabled" must {
      "return OK with the view without looking the upload up" in new Setup {
        given().user.isAuthorised()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        getPage(Some(testReference)).status mustBe OK
        verify(0, getRequestedFor(urlPathEqualTo(upscanDetailsPath)))
      }
    }

    "VrsNewAttachmentJourney is enabled" must {
      "redirect a Failed mandatory document to the new upload summary" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised().upscanApi.fetchUpscanFileDetails(upload(VAT5L, Failed), reference = testReference)
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = getPage(Some(testReference))

        res.status mustBe SEE_OTHER
        res.header(HeaderNames.LOCATION) mustBe Some(uploadSummaryUrl)
      }

      "return OK with the view for a Failed option to tax document" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised().upscanApi.fetchUpscanFileDetails(upload(Attachment1614a, Failed), reference = testReference)
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        getPage(Some(testReference)).status mustBe OK
      }

      "return OK with the view for a mandatory document that has not failed" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised().upscanApi.fetchUpscanFileDetails(upload(VAT5L, InProgress), reference = testReference)
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        getPage(Some(testReference)).status mustBe OK
      }

      "return OK with the view when there is no upload reference in the session" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        getPage(None).status mustBe OK
        verify(0, getRequestedFor(urlPathEqualTo(upscanDetailsPath)))
      }

      "return OK with the view when the upload can no longer be found" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised()
        insertCurrentProfileIntoDb(currentProfile, sessionString)

        getPage(Some(testReference)).status mustBe OK
        verify(1, getRequestedFor(urlPathEqualTo(upscanDetailsPath)))
      }

      "return an error when the upload lookup fails" in new Setup {
        enable(VrsNewAttachmentJourney)
        given().user.isAuthorised()
        insertCurrentProfileIntoDb(currentProfile, sessionString)
        stubFor(get(urlPathEqualTo(upscanDetailsPath)).willReturn(serverError()))

        getPage(Some(testReference)).status mustBe INTERNAL_SERVER_ERROR
      }
    }
  }
}

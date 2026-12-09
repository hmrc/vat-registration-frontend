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
import models.external.upscan.{Failed, InProgress, Ready, UploadDetails, UpscanDetails}
import play.api.http.HeaderNames
import play.api.http.Status.OK
import play.api.libs.ws.WSResponse
import play.api.test.Helpers._
import support.SessionCookieBaker

import java.time.LocalDateTime
import scala.jdk.CollectionConverters._

class DocumentUploadSummaryControllerISpec extends ControllerISpec {

  val pageUrl: String = routes.DocumentUploadSummaryController.show.url
  val continueUrl: String = routes.DocumentUploadSummaryController.continue.url

  val testUpscanDetails: List[UpscanDetails] = List(
    UpscanDetails(
      attachmentType = PrimaryIdentityEvidence,
      reference = "tes-reference",
      fileStatus = Ready,
      uploadDetails = Some(UploadDetails("test-file", "image/gif", LocalDateTime.now(), "checksum", 100))
    )
  )
  val testUpscanDetailsWithMissingUploadDetails: List[UpscanDetails] = List(
    UpscanDetails(attachmentType = PrimaryIdentityEvidence, reference = "tes-reference", fileStatus = Ready)
  )

  def attachmentDetails(attachmentType: AttachmentType): UpscanDetails = UpscanDetails(
    attachmentType = attachmentType,
    reference = "tes-reference",
    fileStatus = Ready,
    uploadDetails = Some(UploadDetails("test-file", "image/gif", LocalDateTime.now(), "checksum", 100))
  )

  val returnFlag: String = CheckYourAnswersReturn.sessionKey
  val cyaUrl: String = controllers.routes.SummaryController.show.url
  val taskListUrl: String = controllers.routes.TaskListController.show.url

  def cookieWithFlag(registrationId: String): (String, String) =
    HeaderNames.COOKIE -> SessionCookieBaker.cookieValue(SessionCookieBaker.cookieData() + (returnFlag -> registrationId))

  def flagIn(res: WSResponse): Option[String] =
    res.cookie("mdtp").map(SessionCookieBaker.getCookieData).flatMap(_.collectFirst { case (key, value) if key.endsWith(returnFlag) => value })

  def cookieIssued(res: WSResponse): Boolean = res.cookie("mdtp").isDefined

  override def afterEach(): Unit = {
    super.afterEach()
    disable(VrsNewAttachmentJourney)
  }

  val justUploadedReference = "just-uploaded-ref"

  def cookieWithUploadReference(reference: String): (String, String) =
    HeaderNames.COOKIE -> SessionCookieBaker.cookieValue(SessionCookieBaker.cookieData() + (FailedUploadRedirect.referenceSessionKey -> reference))

  trait AfterUpload extends Setup {
    def locationAfterUpload(uploads: List[UpscanDetails], incomplete: List[AttachmentType], sessionReference: String): Option[String] = {
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(uploads)
        .attachmentsApi.getIncompleteAttachments(incomplete)
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(pageUrl)(cookieWithUploadReference(sessionReference)).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION)
    }
  }

  s"GET $pageUrl after an identity evidence upload with VrsNewAttachmentJourney enabled" must {
    Seq[(AttachmentType, String)](
      ExtraIdentityEvidence -> "extraIdentityEvidence",
      ExtraTransactorIdentityEvidence -> "extraTransactorIdentityEvidence"
    ).foreach { case (attachmentType, token) =>
      s"return to the $attachmentType page when the file just uploaded is the first of two" in new AfterUpload {
        enable(VrsNewAttachmentJourney)
        locationAfterUpload(
          uploads = List(attachmentDetails(attachmentType).copy(reference = justUploadedReference)),
          incomplete = List(attachmentType),
          sessionReference = justUploadedReference
        ) mustBe Some(routes.UploadAttachmentController.show(token).url)
      }

      s"go to the new upload summary when the $attachmentType file just uploaded completes the pair" in new AfterUpload {
        enable(VrsNewAttachmentJourney)
        locationAfterUpload(
          uploads = List(
            attachmentDetails(attachmentType).copy(reference = "earlier-ref"),
            attachmentDetails(attachmentType).copy(reference = justUploadedReference)
          ),
          incomplete = List(VAT2),
          sessionReference = justUploadedReference
        ) mustBe Some(routes.UploadSummaryController.show.url)
      }
    }

    "go to the new upload summary when the file just uploaded is not identity evidence, even if identity evidence is still needed" in new AfterUpload {
      enable(VrsNewAttachmentJourney)
      locationAfterUpload(
        uploads = List(
          attachmentDetails(ExtraIdentityEvidence).copy(reference = "earlier-ref"),
          attachmentDetails(PrimaryIdentityEvidence).copy(reference = justUploadedReference)
        ),
        incomplete = List(ExtraIdentityEvidence),
        sessionReference = justUploadedReference
      ) mustBe Some(routes.UploadSummaryController.show.url)
    }

    "go to the new upload summary when the identity evidence upload in the session has not finished" in new AfterUpload {
      enable(VrsNewAttachmentJourney)
      locationAfterUpload(
        uploads = List(attachmentDetails(ExtraIdentityEvidence).copy(reference = justUploadedReference, fileStatus = InProgress)),
        incomplete = List(ExtraIdentityEvidence),
        sessionReference = justUploadedReference
      ) mustBe Some(routes.UploadSummaryController.show.url)
    }

    "go to the new upload summary when the session reference matches no upload" in new AfterUpload {
      enable(VrsNewAttachmentJourney)
      locationAfterUpload(
        uploads = List(attachmentDetails(ExtraIdentityEvidence).copy(reference = "earlier-ref")),
        incomplete = List(ExtraIdentityEvidence),
        sessionReference = justUploadedReference
      ) mustBe Some(routes.UploadSummaryController.show.url)
    }
  }

  s"GET $pageUrl after an identity evidence upload with VrsNewAttachmentJourney disabled" must {
    "show the old summary page" in new Setup {
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List(attachmentDetails(ExtraIdentityEvidence).copy(reference = justUploadedReference)))
        .attachmentsApi.getIncompleteAttachments(List(ExtraIdentityEvidence))
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(pageUrl)(cookieWithUploadReference(justUploadedReference)).get())

      res.status mustBe OK
    }
  }

  s"GET $pageUrl with VrsNewAttachmentJourney enabled" must {
    "redirect to the new upload summary when no option to tax document is uploaded" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List(attachmentDetails(VAT2)))
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(pageUrl).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.UploadSummaryController.show.url)
    }

    "redirect to the new upload summary when nothing is uploaded" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(Nil)
        .attachmentsApi.getIncompleteAttachments(List(VAT2))
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(pageUrl).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.UploadSummaryController.show.url)
    }

    "redirect to the new upload summary when the only option to tax record is not Ready" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List(
          attachmentDetails(VAT5L).copy(reference = "vat5l-ready-ref"),
          attachmentDetails(Attachment1614a).copy(reference = "in-progress-1614a-ref", fileStatus = InProgress),
          attachmentDetails(LandPropertyOtherDocs).copy(reference = "failed-other-docs-ref", fileStatus = Failed)
        ))
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(pageUrl).get())

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.UploadSummaryController.show.url)
    }

    "keep the old summary, listing its documents and the add-another question, when a LandPropertyOtherDocs document is uploaded" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(List(
          attachmentDetails(VAT5L).copy(reference = "vat5l-ready-ref"),
          attachmentDetails(LandPropertyOtherDocs).copy(reference = "other-docs-ready-ref")
        ))
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
        .registrationApi.getSection[Attachments](Some(Attachments(
          method = Some(Upload),
          supplyVat1614a = Some(false),
          supplyVat1614h = Some(false),
          supplySupportingDocuments = Some(true)
        )))

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(pageUrl).get())
      val doc = org.jsoup.Jsoup.parse(res.body)

      res.status mustBe OK
      doc.select("a[href*=remove]").size mustBe 2
      doc.select("form[action$=summary] input[type=radio][name=value]").asScala.toList.map(_.attr("value")) mustBe List("true", "false")
      doc.select("form[action$=summary-continue]").size mustBe 0
    }
  }

  s"GET $pageUrl" when {
    "the user has 1 or more documents uploaded" must {
      "return OK with the view" in new Setup {
        given()
          .user.isAuthorised()
          .upscanApi.fetchAllUpscanDetails(testUpscanDetails)
          .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
          .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(pageUrl).get())

        res.status mustBe OK
      }

      "return server error if upload details missing" in new Setup {
        given()
          .user.isAuthorised()
          .upscanApi.fetchAllUpscanDetails(testUpscanDetailsWithMissingUploadDetails)
          .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
          .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))

        insertCurrentProfileIntoDb(currentProfile, sessionString)

        val res: WSResponse = await(buildClient(pageUrl).get())

        res.status mustBe INTERNAL_SERVER_ERROR
      }
    }
  }

  s"POST $continueUrl" must {
    "redirect to Upload Document page if not all required attachments are uploaded" in new Setup {
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails)
        .attachmentsApi.getIncompleteAttachments(List(VAT5L))
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.UploadDocumentController.show.url)
    }

    "redirect to Supply 1614A page if 1614 info is required but incomplete" in new Setup {
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails :+ attachmentDetails(VAT5L))
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.Supply1614AController.show.url)
    }

    "redirect to Supply Supporting Documents page if they are required but none are present" in new Setup {
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails :+ attachmentDetails(VAT5L) :+ attachmentDetails(Attachment1614a))
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload), Some(true), None, Some(true))))

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.SupplySupportingDocumentsController.show.url)
    }

    "redirect to Task List page if all option to tax conditions are met" in new Setup {
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails :+ attachmentDetails(VAT5L) :+ attachmentDetails(LandPropertyOtherDocs))
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload), Some(false), Some(false), Some(true))))

      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(controllers.routes.TaskListController.show.url)
    }
  }

  s"POST $continueUrl returning from Check your answers with VrsNewAttachmentJourney" must {
    "return to Check your answers and clear the marker when the marker is for this registration and nothing is outstanding (C1)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails)
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl)(cookieWithFlag("1")).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(cyaUrl)
      cookieIssued(res) mustBe true
      flagIn(res) mustBe None
    }

    "go to the task list when there is no marker, as before (C2)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails)
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(taskListUrl)
    }

    "go to the task list and leave the marker alone when the marker is for a different registration (C3)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails)
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl)(cookieWithFlag("99")).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(taskListUrl)
      flagIn(res) mustBe Some("99")
    }

    "go to the task list and leave the marker alone when VrsNewAttachmentJourney is disabled (C4)" in new Setup {
      disable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails)
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl)(cookieWithFlag("1")).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(taskListUrl)
      flagIn(res) mustBe Some("1")
    }

    "keep going to Upload Document and keep the marker when something is incomplete (C5)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails)
        .attachmentsApi.getIncompleteAttachments(List(VAT5L))
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl)(cookieWithFlag("1")).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.UploadDocumentController.show.url)
      flagIn(res) mustBe Some("1")
    }

    "keep going to Supply 1614A and keep the marker when the 1614 questions are outstanding (C6)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails :+ attachmentDetails(VAT5L))
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl)(cookieWithFlag("1")).post(""))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.Supply1614AController.show.url)
      flagIn(res) mustBe Some("1")
    }

    "return an error instead of redirecting when the incomplete attachments lookup fails (C7)" in new Setup {
      enable(VrsNewAttachmentJourney)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails)
        .attachmentsApi.getIncompleteAttachmentsFails(INTERNAL_SERVER_ERROR)
        .registrationApi.getSection[Attachments](Some(Attachments(Some(Upload))))
      insertCurrentProfileIntoDb(currentProfile, sessionString)

      val res: WSResponse = await(buildClient(continueUrl)(cookieWithFlag("1")).post(""))

      res.status mustBe INTERNAL_SERVER_ERROR
    }
  }

  s"POST $pageUrl" must {
    "redirect to Upload Supporting Document page if Yes is selected" in new Setup {
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()

      val res: WSResponse = await(buildClient(pageUrl).post(Map("value" -> "true")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(routes.UploadSupportingDocumentController.show.url)
    }

    "redirect to Task list page if No is selected" in new Setup {
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()

      val res: WSResponse = await(buildClient(pageUrl).post(Map("value" -> "false")))

      res.status mustBe SEE_OTHER
      res.header(HeaderNames.LOCATION) mustBe Some(controllers.routes.TaskListController.show.url)
    }

    "return a 400 if nothing is selected" in new Setup {
      insertCurrentProfileIntoDb(currentProfile, sessionString)
      given()
        .user.isAuthorised()
        .upscanApi.fetchAllUpscanDetails(testUpscanDetails)
        .attachmentsApi.getIncompleteAttachments(List.empty[AttachmentType])

      val res: WSResponse = await(buildClient(pageUrl).post(Map[String, String]()))

      res.status mustBe BAD_REQUEST
    }
  }
}

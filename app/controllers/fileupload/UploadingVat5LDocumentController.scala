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

package controllers.fileupload

import config.{BaseControllerComponents, FrontendAppConfig}
import controllers.BaseController
import models.CurrentProfile
import models.api.{Attachment1614a, Attachment1614h, AttachmentType, LandPropertyOtherDocs, VAT5L}
import models.external.upscan.{Failed, FailureDetails, InProgress, Ready, UpscanDetails}
import play.api.libs.json.Json
import play.api.mvc.{Action, AnyContent, Call, Request}
import services.{SessionService, UpscanService}
import uk.gov.hmrc.auth.core.AuthConnector
import uk.gov.hmrc.http.InternalServerException
import views.html.fileupload.UploadingVat5LDocument

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class UploadingVat5LDocumentController @Inject()(uploadingDocument: UploadingVat5LDocument,
                                            upscanService: UpscanService,
                                            val authConnector: AuthConnector,
                                            val sessionService: SessionService
                                           )(implicit appConfig: FrontendAppConfig,
                                             val executionContext: ExecutionContext,
                                             baseControllerComponents: BaseControllerComponents)
  extends BaseController with NewAttachmentJourneyGuard {

  def show: Action[AnyContent] = onNewAttachmentJourney { implicit request =>
    implicit profile =>
      val reference = request.session.get("reference").getOrElse(throw new InternalServerException("Upscan document reference not in session"))
      upscanService.fetchUpscanFileDetails(profile.registrationId, reference).map{ upscanDetails =>
        Ok(uploadingDocument(upscanDetails))
      }
  }

  def poll(reference: String): Action[AnyContent] = onNewAttachmentJourney { implicit request =>
    implicit profile =>
      upscanService.fetchUpscanFileDetails(profile.registrationId, reference).map { details =>
        UploadOutcomeLog.message("UploadingVat5LDocumentController][poll", profile.registrationId, details).foreach(logger.info(_))
        Ok(
          Json.obj("status" -> Json.toJson(details.fileStatus)) ++
            details.failureDetails.fold(Json.obj())(failure => Json.obj("reason" -> failure.failureReason))
        )
      }
  }

  def submit(reference: String): Action[AnyContent] = onNewAttachmentJourney { implicit request =>
    implicit profile =>
      upscanService.fetchUpscanFileDetails(profile.registrationId, reference).flatMap { details =>
        UploadOutcomeLog.message("UploadingVat5LDocumentController][submit", profile.registrationId, details).foreach(logger.info(_))
        details.fileStatus match {
          case InProgress => Future.successful(Redirect(routes.UploadingVat5LDocumentController.show))
          case Ready =>
            details.attachmentType match {
              case VAT5L =>
                logger.info(s"[UploadingVat5LDocumentController][submit] VAT5L uploaded; continuing to supporting documents. regId ${profile.registrationId}")
                Future.successful(Redirect(routes.SupportingDocumentsController.show))
              case LandPropertyOtherDocs => Future.successful(Redirect(routes.UploadedSupportingDocumentsController.show))
              case Attachment1614a => deleteOtherUploads(details).map(_ => Redirect(routes.VAT1614HController.show))
              case Attachment1614h => deleteOtherUploads(details).map(_ => Redirect(routes.UploadedVat5LDocumentsController.show))
              case _ => Future.successful(Redirect(routes.UploadedVat5LDocumentsController.show))
            }
          case Failed =>
            upscanService.deleteUpscanDetails(profile.registrationId, reference).map { _ =>
              Redirect(uploadPage(details.attachmentType).url, Map("errorCode" -> Seq(errorCode(details))))
            }
        }
      }
  }

  private def uploadPage(attachmentType: AttachmentType): Call =
    attachmentType match {
      case Attachment1614a => routes.VAT1614AUploadController.show
      case Attachment1614h => routes.VAT1614HUploadController.show
      case LandPropertyOtherDocs => routes.SupportingDocumentUploadController.show
      case _ => routes.UploadDocumentController.show
    }

  private def deleteOtherUploads(details: UpscanDetails)
                                (implicit request: Request[AnyContent], profile: CurrentProfile): Future[Seq[Boolean]] =
    upscanService.fetchAllUpscanDetails(profile.registrationId).flatMap { allUploads =>
      val otherUploads = allUploads.filter { upload =>
        upload.attachmentType == details.attachmentType && upload.reference != details.reference
      }
      Future.traverse(otherUploads)(upload => upscanService.deleteUpscanDetails(profile.registrationId, upload.reference))
    }

  private def errorCode(details: UpscanDetails): String =
    details.failureDetails.map(_.failureReason) match {
      case Some(FailureDetails.rejectedKey) => "InvalidFileType"
      case Some(FailureDetails.quarantineKey) => "Quarantine"
      case _ => "Unknown"
    }
}

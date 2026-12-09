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
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import featuretoggle.FeatureToggleSupport
import models.CurrentProfile
import models.api.{AttachmentType, ExtraIdentityEvidence, ExtraTransactorIdentityEvidence, PrimaryIdentityEvidence, PrimaryTransactorIdentityEvidence, VAT5L}
import models.external.upscan.{Failed, Ready, UpscanDetails, UpscanResponse}
import play.api.mvc.{Action, AnyContent, Request, Result}
import play.twirl.api.Html
import services._
import uk.gov.hmrc.auth.core.AuthConnector
import viewmodels.UploadDocumentHintBuilder
import views.html.fileupload.{UploadDocumentNewJourney, UploadIdentityEvidence, UploadProofOfIdentity}

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class UploadAttachmentController @Inject()(viewNewAttachmentJourney: UploadDocumentNewJourney,
                                           viewIdentityEvidence: UploadIdentityEvidence,
                                           viewProofOfIdentity: UploadProofOfIdentity,
                                           upscanService: UpscanService,
                                           attachmentsService: AttachmentsService,
                                           applicantDetailsService: ApplicantDetailsService,
                                           transactorDetailsService: TransactorDetailsService,
                                           uploadDocumentHint: UploadDocumentHintBuilder,
                                           val authConnector: AuthConnector,
                                           val sessionService: SessionService
                                          )(implicit appConfig: FrontendAppConfig,
                                            val executionContext: ExecutionContext,
                                            baseControllerComponents: BaseControllerComponents)
  extends BaseController with SessionProfile with FeatureToggleSupport {

  def show(attachmentType: String): Action[AnyContent] = isAuthenticatedWithProfile {
    implicit request =>
      implicit profile =>
        val summary = Future.successful(Redirect(routes.UploadSummaryController.show))
        AttachmentType.inverseMap.get(attachmentType).filter(_ => isEnabled(VrsNewAttachmentJourney)) match {
          case None => summary
          case Some(requested) =>
            attachmentsService.getIncompleteAttachments(profile.registrationId).flatMap { incomplete =>
              if (incomplete.contains(requested)) {
                servePage(requested, attachmentType, incomplete).map(CheckYourAnswersReturn.markIfRequested(_))
              } else {
                requested match {
                  case ExtraIdentityEvidence =>
                    serveUploaded(requested, incomplete, applicantName)
                  case ExtraTransactorIdentityEvidence =>
                    serveUploaded(requested, incomplete, transactorName)
                  case _ =>
                    summary
                }
              }
            }
        }
  }

  def continue: Action[AnyContent] = isAuthenticatedWithProfile {
    implicit request =>
      implicit profile =>
        if (isEnabled(VrsNewAttachmentJourney) && CheckYourAnswersReturn.isMarked(request, profile.registrationId)) {
          attachmentsService.getIncompleteAttachments(profile.registrationId).map { incomplete =>
            if (incomplete.isEmpty) {
              logger.info(s"[UploadAttachmentController][continue] Returning to check your answers. regId ${profile.registrationId}")
              Redirect(controllers.routes.SummaryController.show).removingFromSession(CheckYourAnswersReturn.sessionKey)
            } else {
              Redirect(routes.UploadSummaryController.show)
            }
          }
        } else {
          Future.successful(Redirect(routes.UploadSummaryController.show))
        }
  }

  private def applicantName(implicit request: Request[_], profile: CurrentProfile): Future[Option[String]] =
    applicantDetailsService.getApplicantDetails.map(_.personalDetails.map(_.fullName))

  private def transactorName(implicit request: Request[_], profile: CurrentProfile): Future[Option[String]] =
    transactorDetailsService.getTransactorDetails.map(_.personalDetails.map(_.fullName))

  private def serveUploaded(requested: AttachmentType, incomplete: List[AttachmentType], optName: => Future[Option[String]])
                           (implicit request: Request[_], profile: CurrentProfile): Future[Result] =
    uploadedFiles(requested).flatMap {
      case Nil =>
        Future.successful(Redirect(routes.UploadSummaryController.show))
      case files =>
        optName.map { name =>
          CheckYourAnswersReturn.markIfRequested(Ok(viewIdentityEvidence(
            None, name, uploadedCount(requested, incomplete), files, None
          )))
        }
    }

  private def uploadedFiles(requested: AttachmentType)(implicit request: Request[_], profile: CurrentProfile): Future[Seq[UpscanDetails]] =
    upscanService.fetchAllUpscanDetails(profile.registrationId).map { records =>
      records.filter(r => r.attachmentType == requested && r.fileStatus == Ready)
    }

  private def uploadedCount(requested: AttachmentType, incomplete: List[AttachmentType]): Int =
    UploadAttachmentController.extraIdentityEvidenceRequired - incomplete.count(_ == requested)

  private def servePage(requested: AttachmentType, token: String, incomplete: List[AttachmentType])
                       (implicit request: Request[_], profile: CurrentProfile): Future[Result] =
    for {
      _ <- deleteFailedRecords(requested)
      upscanResponse <- upscanService.initiateUpscan(
        profile.registrationId,
        requested,
        errorRedirectUrl = routes.UploadAttachmentController.show(token).url,
        successRedirectUrl = successRedirectUrl(requested)
      )
      page <- renderPage(requested, incomplete, upscanResponse)
    } yield Ok(page).addingToSession("reference" -> upscanResponse.reference)

  private def successRedirectUrl(requested: AttachmentType): String =
    if (requested == VAT5L) routes.UploadingVat5LDocumentController.show.url
    else routes.UploadingDocumentController.show.url

  private def deleteFailedRecords(requested: AttachmentType)(implicit request: Request[_], profile: CurrentProfile): Future[Seq[Boolean]] =
    upscanService.fetchAllUpscanDetails(profile.registrationId).flatMap { records =>
      Future.traverse(records.filter(r => r.attachmentType == requested && r.fileStatus == Failed)) { record =>
        upscanService.deleteUpscanDetails(profile.registrationId, record.reference)
      }
    }

  private def renderPage(requested: AttachmentType, incomplete: List[AttachmentType], upscanResponse: UpscanResponse)
                        (implicit request: Request[_], profile: CurrentProfile): Future[Html] = {
    val optErrorCode = request.getQueryString("errorCode")
    requested match {
      case PrimaryIdentityEvidence | PrimaryTransactorIdentityEvidence =>
        uploadDocumentHint.identityEvidencePerson(requested).map { optPerson =>
          viewProofOfIdentity(upscanResponse, optPerson, optErrorCode)
        }
      case ExtraIdentityEvidence =>
        for {
          files <- uploadedFiles(requested)
          optName <- applicantName
        } yield viewIdentityEvidence(Some(upscanResponse), optName, uploadedCount(requested, incomplete), files, optErrorCode)
      case ExtraTransactorIdentityEvidence =>
        for {
          files <- uploadedFiles(requested)
          optName <- transactorName
        } yield viewIdentityEvidence(Some(upscanResponse), optName, uploadedCount(requested, incomplete), files, optErrorCode)
      case _ =>
        uploadDocumentHint.build(requested).map { hintHtml =>
          viewNewAttachmentJourney(upscanResponse, Some(hintHtml), requested, optErrorCode)
        }
    }
  }
}

object UploadAttachmentController {
  val extraIdentityEvidenceRequired = 2
}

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
import forms.RemoveUploadedDocumentForm
import models.CurrentProfile
import models.api.{AttachmentType, LandPropertyOtherDocs}
import play.api.mvc.{Action, AnyContent, Request, Result}
import services.{SessionProfile, SessionService, UpscanService}
import uk.gov.hmrc.auth.core.AuthConnector
import uk.gov.hmrc.http.NotFoundException
import views.html.fileupload.RemoveSupportingDocument

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class RemoveSupportingDocumentController @Inject()(val authConnector: AuthConnector,
                                                   val sessionService: SessionService,
                                                   upscanService: UpscanService,
                                                   view: RemoveSupportingDocument)
                                                 (implicit appConfig: FrontendAppConfig,
                                                   val executionContext: ExecutionContext,
                                                   baseControllerComponents: BaseControllerComponents)
  extends BaseController with SessionProfile with NewAttachmentJourneyGuard {

  private val removableTypes: Set[AttachmentType] = Set[AttachmentType](LandPropertyOtherDocs)

  def show(reference: String): Action[AnyContent] = onNewAttachmentJourney {
    implicit request =>
      implicit profile =>
        withRemovableDocument(reference) { fileName =>
          Future.successful(Ok(view(RemoveUploadedDocumentForm(fileName).form, reference, fileName)))
        }
  }

  def submit(reference: String): Action[AnyContent] = onNewAttachmentJourney {
    implicit request =>
      implicit profile =>
        withRemovableDocument(reference) { fileName =>
          RemoveUploadedDocumentForm(fileName).form.bindFromRequest().fold(
            errors => Future.successful(BadRequest(view(errors, reference, fileName))),
            remove =>
              if (remove) {
                upscanService.deleteUpscanDetails(profile.registrationId, reference).map(_ => redirectToList)
              } else {
                Future.successful(redirectToList)
              }
          )
        }
  }

  private def redirectToList: Result = Redirect(routes.UploadedSupportingDocumentsController.show)

  private def withRemovableDocument(reference: String)(withFileName: String => Future[Result])
                                   (implicit request: Request[AnyContent], profile: CurrentProfile): Future[Result] =
    upscanService.fetchUpscanFileDetails(profile.registrationId, reference)
      .map(Option(_))
      .recover { case _: NotFoundException => None }
      .flatMap { upscanDetails =>
        val fileName = for {
          details <- upscanDetails if removableTypes.contains(details.attachmentType)
          uploadDetails <- details.uploadDetails
        } yield uploadDetails.fileName
        fileName.fold(Future.successful(redirectToList))(withFileName)
      }
}

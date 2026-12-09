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

package controllers.attachments

import config.{AuthClientConnector, BaseControllerComponents, FrontendAppConfig}
import controllers.BaseController
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import featuretoggle.FeatureToggleSupport
import forms.PostDocumentsChangeForm
import models.CurrentProfile
import models.api.{Post, Upload}
import play.api.mvc.{Action, AnyContent, Request, Result}
import services.{AttachmentsService, SessionProfile, SessionService, UpscanService}
import utils.LoggingUtil
import views.html.attachments.PostDocumentsChange

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class PostDocumentsChangeController @Inject()(val authConnector: AuthClientConnector,
                                              val sessionService: SessionService,
                                              attachmentsService: AttachmentsService,
                                              upscanService: UpscanService,
                                              postDocumentsChangePage: PostDocumentsChange
                                             )(implicit appConfig: FrontendAppConfig,
                                               val executionContext: ExecutionContext,
                                               baseControllerComponents: BaseControllerComponents)
  extends BaseController with SessionProfile with FeatureToggleSupport with LoggingUtil {

  val show: Action[AnyContent] = isAuthenticatedWithProfile { implicit request => implicit profile =>
    whenUploadMethod {
      Future.successful(Ok(postDocumentsChangePage(PostDocumentsChangeForm())))
    }
  }

  val submit: Action[AnyContent] = isAuthenticatedWithProfile { implicit request => implicit profile =>
    whenUploadMethod {
      PostDocumentsChangeForm().bindFromRequest().fold(
        formWithErrors => {
          logger.warn("[PostDocumentsChangeController][submit] No answer selected")
          Future.successful(BadRequest(postDocumentsChangePage(formWithErrors)))
        },
        {
          case true =>
            logger.info("[PostDocumentsChangeController][submit] Yes selected; deleting uploads and changing to Post")
            for {
              _ <- upscanService.deleteAllUpscanDetails(profile.registrationId)
              _ <- attachmentsService.storeAttachmentDetails(profile.registrationId, Post)
            } yield Redirect(routes.DocumentsPostController.show)
          case false =>
            logger.info("[PostDocumentsChangeController][submit] No selected; returning to check your answers")
            Future.successful(Redirect(controllers.routes.SummaryController.show))
        }
      )
    }
  }

  private def whenUploadMethod(body: => Future[Result])(implicit request: Request[_], profile: CurrentProfile): Future[Result] =
    if (!isEnabled(VrsNewAttachmentJourney)) {
      Future.successful(Redirect(controllers.routes.SummaryController.show))
    } else {
      attachmentsService.getAttachmentDetails(profile.registrationId).flatMap {
        case Some(attachments) if attachments.method.contains(Upload) => body
        case _ => Future.successful(Redirect(controllers.routes.SummaryController.show))
      }
    }
}

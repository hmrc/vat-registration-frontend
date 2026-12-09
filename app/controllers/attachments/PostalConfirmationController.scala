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
import forms.PostalConfirmationPageForm
import models.CurrentProfile
import play.api.mvc.{Action, AnyContent, Request, Result}
import services._
import views.html.attachments.PostalConfirmation

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}
import models.api.{Post, Upload}
import utils.LoggingUtil

@Singleton
class PostalConfirmationController @Inject()(val authConnector: AuthClientConnector,
                                             val sessionService: SessionService,
                                             val attachmentsService: AttachmentsService,
                                             val upscanService: UpscanService,
                                             postalConfirmationPage: PostalConfirmation)
                                            (implicit appConfig: FrontendAppConfig,
                                                    val executionContext: ExecutionContext,
                                                    baseControllerComponents: BaseControllerComponents)
  extends BaseController with SessionProfile with FeatureToggleSupport with LoggingUtil {

  val show: Action[AnyContent] = isAuthenticatedWithProfile { implicit request => implicit profile =>
    whenNoUploads {
      logger.info("[PostalConfirmationController][show] Loading postal confirmation page")
      Future.successful(Ok(postalConfirmationPage(PostalConfirmationPageForm())))
    }
  }

  val submit: Action[AnyContent] = isAuthenticatedWithProfile { implicit request => implicit profile =>
    whenNoUploads {
      PostalConfirmationPageForm().bindFromRequest().fold(
        formWithErrors => {
          logger.warn("[PostalConfirmationController][submit] No answer selected")
          Future.successful(BadRequest(postalConfirmationPage(formWithErrors)))
        },
        {
          case true =>
            logger.info("[PostalConfirmationController][submit] Yes selected; redirecting to Post Documents page")
            for {
              _ <- upscanService.deleteAllUpscanDetails(profile.registrationId)
              _ <- attachmentsService.storeAttachmentDetails(profile.registrationId, Post)
            } yield Redirect(routes.DocumentsPostController.show)
          case false =>
            logger.info("[PostalConfirmationController][submit] No selected; redirecting to Upload summary page")
            attachmentsService.storeAttachmentDetails(profile.registrationId, Upload)
              .map(_ => Redirect(controllers.fileupload.routes.UploadSummaryController.show))
        }
      )
    }
  }

  private def whenNoUploads(body: => Future[Result])(implicit request: Request[_], profile: CurrentProfile): Future[Result] =
    if (!isEnabled(VrsNewAttachmentJourney)) {
      Future.successful(Redirect(controllers.routes.TaskListController.show))
    } else {
      upscanService.fetchAllUpscanDetails(profile.registrationId).flatMap { details =>
        if (details.nonEmpty) {
          Future.successful(Redirect(routes.PostDocumentsChangeController.show))
        } else {
          body
        }
      }
    }

}

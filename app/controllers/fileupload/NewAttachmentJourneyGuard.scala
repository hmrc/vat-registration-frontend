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

import config.FrontendAppConfig
import controllers.BaseController
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import featuretoggle.FeatureToggleSupport
import models.CurrentProfile
import play.api.mvc.{Action, AnyContent, Request, Result}

import scala.concurrent.Future

trait NewAttachmentJourneyGuard extends FeatureToggleSupport {
  self: BaseController =>

  def onNewAttachmentJourney(f: Request[AnyContent] => CurrentProfile => Future[Result])
                            (implicit appConfig: FrontendAppConfig): Action[AnyContent] =
    isAuthenticatedWithProfile { request =>
      profile =>
        if (isEnabled(VrsNewAttachmentJourney)) {
          f(request)(profile)
        } else {
          Future.successful(Redirect(controllers.routes.TaskListController.show))
        }
    }
}

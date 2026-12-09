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
import models.external.upscan.Failed
import play.api.mvc.{Request, Result}
import services.UpscanService
import uk.gov.hmrc.http.NotFoundException

import scala.concurrent.Future

trait FailedUploadRedirect extends FeatureToggleSupport {
  self: BaseController =>

  val upscanService: UpscanService

  protected def uploadSummaryOr(oldJourneyPage: => Result)(implicit request: Request[_], profile: CurrentProfile, appConfig: FrontendAppConfig): Future[Result] =
    request.session.get(FailedUploadRedirect.referenceSessionKey).filter(_ => isEnabled(VrsNewAttachmentJourney)) match {
      case Some(reference) =>
        upscanService.fetchUpscanFileDetails(profile.registrationId, reference).map { details =>
          if (details.fileStatus == Failed && !DocumentUploadSummaryController.optionToTaxAttachmentTypes.contains(details.attachmentType)) {
            Redirect(routes.UploadSummaryController.show)
          } else {
            oldJourneyPage
          }
        }.recover {
          case _: NotFoundException => oldJourneyPage
        }
      case None =>
        Future.successful(oldJourneyPage)
    }
}

object FailedUploadRedirect {
  val referenceSessionKey = "reference"
}

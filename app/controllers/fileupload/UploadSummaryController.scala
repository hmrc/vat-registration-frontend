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
import models.api.{IdentityEvidence, TransactorIdentityEvidence}
import play.api.mvc.{Action, AnyContent}
import services._
import uk.gov.hmrc.auth.core.AuthConnector
import viewmodels.{UploadCompleted, UploadSummaryRowBuilder}
import views.html.attachments.UploadDocumentsNewJourney

import javax.inject.Inject
import scala.concurrent.{ExecutionContext, Future}

class UploadSummaryController @Inject()(view: UploadDocumentsNewJourney,
                                        upscanService: UpscanService,
                                        attachmentsService: AttachmentsService,
                                        applicantDetailsService: ApplicantDetailsService,
                                        transactorDetailsService: TransactorDetailsService,
                                        rowBuilder: UploadSummaryRowBuilder,
                                        val authConnector: AuthConnector,
                                        val sessionService: SessionService
                                       )(implicit appConfig: FrontendAppConfig,
                                         val executionContext: ExecutionContext,
                                         baseControllerComponents: BaseControllerComponents)
extends BaseController with SessionProfile with FeatureToggleSupport {

  def show(): Action[AnyContent] = isAuthenticatedWithProfile {
    implicit request => implicit profile => {
      if (isEnabled(VrsNewAttachmentJourney)) {
        for {
          required <- attachmentsService.getAttachmentList(profile.registrationId)
          incomplete <- attachmentsService.getIncompleteAttachments(profile.registrationId)
          upscanDetails <- upscanService.fetchAllUpscanDetails(profile.registrationId)
          applicantName <- if (required.contains(IdentityEvidence)) {
            applicantDetailsService.getApplicantDetails.map(_.personalDetails.map(_.fullName))
          } else {
            Future.successful(None)
          }
          transactorName <- if (required.contains(TransactorIdentityEvidence)) {
            transactorDetailsService.getTransactorDetails.map(_.personalDetails.map(_.fullName))
          } else {
            Future.successful(None)
          }
        } yield {
          rowBuilder.build(required, incomplete, upscanDetails, applicantName, transactorName) match {
            case Some(rows) =>
              val completed = rows.count(_.status == UploadCompleted)
              logger.info(s"[UploadSummaryController][show] Upload summary shown. regId ${profile.registrationId} completed $completed outstanding ${rows.size - completed}")
              CheckYourAnswersReturn.markIfRequested(Ok(view(rows)))
            case None => Redirect(controllers.routes.TaskListController.show)
          }
        }
      } else {
        Future.successful(Redirect(controllers.routes.TaskListController.show))
      }
    }
  }

}

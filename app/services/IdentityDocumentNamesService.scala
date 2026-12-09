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

package services

import models.CurrentProfile
import models.api.{IdentityEvidence, TransactorIdentityEvidence}
import play.api.mvc.Request
import uk.gov.hmrc.http.HeaderCarrier

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class IdentityDocumentNamesService @Inject()(attachmentsService: AttachmentsService,
                                             applicantDetailsService: ApplicantDetailsService,
                                             transactorDetailsService: TransactorDetailsService)
                                            (implicit ec: ExecutionContext) {

  def namesRequiringIdentityDocuments(implicit profile: CurrentProfile, hc: HeaderCarrier, request: Request[_]): Future[Seq[String]] =
    for {
      attachments <- attachmentsService.getAttachmentList(profile.registrationId)
      applicantName <- if (attachments.contains(IdentityEvidence)) {
        applicantDetailsService.getApplicantDetails.map(_.personalDetails.map(_.fullName))
      } else {
        Future.successful(None)
      }
      transactorName <- if (attachments.contains(TransactorIdentityEvidence)) {
        transactorDetailsService.getTransactorDetails.map(_.personalDetails.map(_.fullName))
      } else {
        Future.successful(None)
      }
    } yield Seq(applicantName, transactorName).flatten
}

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

import config.FrontendAppConfig
import featuretoggle.FeatureSwitch.VrsNewAttachmentJourney
import featuretoggle.FeatureToggleSupport.isEnabled
import models.api.{AttachmentMethod, AttachmentType, Post, Upload, VatScheme}
import models.error.MissingAnswerException
import play.api.i18n.Messages
import play.api.mvc.Request
import uk.gov.hmrc.govukfrontend.views.viewmodels.accordion.Section
import uk.gov.hmrc.govukfrontend.views.viewmodels.content.{HtmlContent, Text}
import uk.gov.hmrc.http.HeaderCarrier
import viewmodels.{AdditionalDocumentsSummaryBuilder, UploadSummaryRow, UploadSummaryRowBuilder}

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class AdditionalDocumentsSummaryService @Inject()(attachmentsService: AttachmentsService,
                                                  upscanService: UpscanService,
                                                  uploadSummaryRowBuilder: UploadSummaryRowBuilder,
                                                  additionalDocumentsSummaryBuilder: AdditionalDocumentsSummaryBuilder
                                                 )(implicit ec: ExecutionContext) {

  import AdditionalDocumentsSummaryService._

  def getSection(vatScheme: VatScheme)(implicit hc: HeaderCarrier, messages: Messages, appConfig: FrontendAppConfig, request: Request[_]): Future[Option[Section]] =
    if (!isEnabled(VrsNewAttachmentJourney)) {
      Future.successful(None)
    } else {
      attachmentsService.getAttachmentList(vatScheme.registrationId).flatMap { required =>
        vatScheme.attachments.flatMap(_.method) match {
          case Some(method) if required.nonEmpty => sectionFor(vatScheme, method, required)
          case _ => Future.successful(None)
        }
      }
    }

  private def sectionFor(vatScheme: VatScheme, method: AttachmentMethod, required: List[AttachmentType])
                        (implicit hc: HeaderCarrier, messages: Messages, request: Request[_]): Future[Option[Section]] =
    uploadRowsFor(vatScheme, method, required).map { rows =>
      Some(Section(
        headingContent = Text(messages(HeadingKey)),
        content = HtmlContent(additionalDocumentsSummaryBuilder.build(method, rows))
      ))
    }

  private def uploadRowsFor(vatScheme: VatScheme, method: AttachmentMethod, required: List[AttachmentType])
                           (implicit hc: HeaderCarrier, messages: Messages, request: Request[_]): Future[Seq[UploadSummaryRow]] =
    method match {
      case Upload =>
        upscanService.fetchAllUpscanDetails(vatScheme.registrationId).flatMap { upscanDetails =>
          val applicantName = vatScheme.applicantDetails.flatMap(_.personalDetails).map(_.fullName)
          val transactorName = vatScheme.transactorDetails.flatMap(_.personalDetails).map(_.fullName)
          uploadSummaryRowBuilder.build(required, Nil, upscanDetails, applicantName, transactorName) match {
            case Some(rows) => Future.successful(rows)
            case None => Future.failed(MissingAnswerException(MissingNameSectionKey))
          }
        }
      case Post =>
        Future.successful(Seq.empty)
    }
}

object AdditionalDocumentsSummaryService {
  val HeadingKey = "cya.heading.additionalDocuments"
  val MissingNameSectionKey = "tasklist.attachments.newAttachmentsJourney.heading"
}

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

package viewmodels

import controllers.fileupload.routes
import models.api._
import models.external.upscan.{Failed, FailureDetails, Ready, UpscanDetails}
import play.api.i18n.Messages

import javax.inject.Singleton

sealed trait UploadSummaryStatus

case object UploadNotStarted extends UploadSummaryStatus

case object UploadPartlyDone extends UploadSummaryStatus

case object UploadCompleted extends UploadSummaryStatus

case object UploadFailed extends UploadSummaryStatus

case class UploadSummaryAction(messageKey: String, url: String, hiddenText: String)

case class UploadSummaryRow(id: String,
                            attachmentType: AttachmentType,
                            label: String,
                            fileNames: Seq[String],
                            status: UploadSummaryStatus,
                            errorKey: Option[String],
                            action: Option[UploadSummaryAction])

@Singleton
class UploadSummaryRowBuilder {

  import UploadSummaryRowBuilder._

  def build(required: List[AttachmentType],
            incomplete: List[AttachmentType],
            upscanDetails: Seq[UpscanDetails],
            applicantName: Option[String],
            transactorName: Option[String])(implicit messages: Messages): Option[Seq[UploadSummaryRow]] = {

    def row(attachmentType: AttachmentType, label: String): UploadSummaryRow =
      buildRow(attachmentType, label, incomplete, upscanDetails.filter(_.attachmentType == attachmentType))

    val formRows: Seq[UploadSummaryRow] = FormTypes.filter(required.contains).map { attachmentType =>
      row(attachmentType, messages(s"$FormLabelKeyPrefix${attachmentType.typeName}"))
    }

    val identityParents: Seq[AttachmentType] = IdentityParents.filter(required.contains)

    val identityRows: Seq[Option[Seq[UploadSummaryRow]]] = identityParents.flatMap {
      case IdentityEvidence =>
        Some(applicantName.map(identityPair(PrimaryIdentityEvidence, ExtraIdentityEvidence, _, row)))
      case TransactorIdentityEvidence =>
        Some(transactorName.map(identityPair(PrimaryTransactorIdentityEvidence, ExtraTransactorIdentityEvidence, _, row)))
      case _ =>
        None
    }

    identityRows.foldLeft(Option(formRows)) {
      (acc, next) => acc.flatMap(rows => next.map(rows ++ _))
    }
  }

  private def identityPair(primary: AttachmentType,
                           extra: AttachmentType,
                           name: String,
                           row: (AttachmentType, String) => UploadSummaryRow)(implicit messages: Messages): Seq[UploadSummaryRow] =
    Seq(
      row(primary, messages(ProofOfIdentityKey, name)),
      row(extra, messages(IdentityEvidenceKey, name))
    )

  private def buildRow(attachmentType: AttachmentType,
                       label: String,
                       incomplete: List[AttachmentType],
                       records: Seq[UpscanDetails]): UploadSummaryRow = {
    val token = AttachmentType.map.get(attachmentType)
    val ready = records.filter(_.fileStatus == Ready)
    val firstFailed = records.find(_.fileStatus == Failed)
    val isFormRow = FormTypes.contains(attachmentType)

    val status: UploadSummaryStatus =
      if (!incomplete.contains(attachmentType)) UploadCompleted
      else if (firstFailed.isDefined) UploadFailed
      else if (ready.nonEmpty) UploadPartlyDone
      else UploadNotStarted

    def uploadAction: Option[UploadSummaryAction] =
      token.map(t => UploadSummaryAction(UploadActionKey, routes.UploadAttachmentController.show(t).url, label))

    def changeAction: Option[UploadSummaryAction] =
      token.map(t => UploadSummaryAction(ChangeActionKey, routes.UploadAttachmentController.show(t).url, label))

    def removeAction(record: Option[UpscanDetails]): Option[UploadSummaryAction] =
      record.map(r => UploadSummaryAction(RemoveActionKey, routes.RemoveDocumentController.show(r.reference).url, label))

    def vat5LDocumentsAction: Option[UploadSummaryAction] =
      Some(UploadSummaryAction(ChangeActionKey, routes.UploadedVat5LDocumentsController.show.url, label))

    val action: Option[UploadSummaryAction] = status match {
      case UploadNotStarted | UploadPartlyDone => uploadAction
      case UploadCompleted if attachmentType == VAT5L => vat5LDocumentsAction
      case UploadCompleted if isFormRow || PrimaryIdentityTypes.contains(attachmentType) => removeAction(ready.headOption)
      case UploadCompleted if ExtraIdentityTypes.contains(attachmentType) => changeAction
      case UploadCompleted => None
      case UploadFailed if isFormRow => removeAction(firstFailed)
      case UploadFailed => uploadAction
    }

    val errorKey: Option[String] = firstFailed.filter(_ => status == UploadFailed).map { failed =>
      failed.failureDetails.map(_.failureReason) match {
        case Some(FailureDetails.quarantineKey) => VirusErrorKey
        case Some(FailureDetails.rejectedKey) => InvalidFileTypeErrorKey
        case _ => NotUploadedErrorKey
      }
    }

    UploadSummaryRow(
      id = RowIdPrefix + token.getOrElse(attachmentType.typeName),
      attachmentType = attachmentType,
      label = label,
      fileNames = ready.flatMap(_.uploadDetails.map(_.fileName)),
      status = status,
      errorKey = errorKey,
      action = action
    )
  }
}

object UploadSummaryRowBuilder {
  val FormTypes: Seq[AttachmentType] = Seq(VAT2, VAT51, TaxRepresentativeAuthorisation, VAT5L)
  val IdentityParents: Seq[AttachmentType] = Seq(IdentityEvidence, TransactorIdentityEvidence)
  val PrimaryIdentityTypes: Seq[AttachmentType] = Seq(PrimaryIdentityEvidence, PrimaryTransactorIdentityEvidence)
  val ExtraIdentityTypes: Seq[AttachmentType] = Seq(ExtraIdentityEvidence, ExtraTransactorIdentityEvidence)

  val RowIdPrefix = "upload-row-"
  val FormLabelKeyPrefix = "vRSNewAttachmentsJourney.removeDocument.documentType."
  val ProofOfIdentityKey = "fileUpload.summary.proofOfIdentity"
  val IdentityEvidenceKey = "fileUpload.summary.identityEvidence"
  val UploadActionKey = "fileUpload.summary.upload"
  val RemoveActionKey = "fileUpload.summary.remove"
  val ChangeActionKey = "app.common.change"
  val VirusErrorKey = "fileUpload.summary.error.virus"
  val NotUploadedErrorKey = "fileUpload.summary.error.notUploaded"
  val InvalidFileTypeErrorKey = "fileUpload.error.InvalidFileType"
}

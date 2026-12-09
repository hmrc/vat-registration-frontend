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

import models.api._
import models.external.upscan._
import play.api.i18n.{Lang, Messages, MessagesApi}
import testHelpers.VatRegSpec

import java.time.LocalDateTime

class UploadSummaryRowBuilderSpec extends VatRegSpec {

  implicit val messages: Messages = app.injector.instanceOf[MessagesApi].preferred(Seq(Lang("en")))

  val builder = new UploadSummaryRowBuilder

  val applicantName = "Alice Applicant"
  val transactorName = "Tom Transactor"

  def details(attachmentType: AttachmentType,
              reference: String,
              status: FileStatus,
              fileName: Option[String] = None,
              failureReason: Option[String] = None): UpscanDetails =
    UpscanDetails(
      attachmentType = attachmentType,
      reference = reference,
      fileStatus = status,
      uploadDetails = fileName.map(UploadDetails(_, "application/pdf", LocalDateTime.of(2026, 1, 1, 0, 0), "checksum", 1)),
      failureDetails = failureReason.map(FailureDetails(_, "failure message"))
    )

  def build(required: List[AttachmentType],
            incomplete: List[AttachmentType],
            upscan: Seq[UpscanDetails] = Nil,
            applicant: Option[String] = Some(applicantName),
            transactor: Option[String] = Some(transactorName)): Seq[UploadSummaryRow] =
    builder.build(required, incomplete, upscan, applicant, transactor).getOrElse(fail("expected rows"))

  def rowFor(rows: Seq[UploadSummaryRow], label: String): UploadSummaryRow =
    rows.find(_.label == label).getOrElse(fail(s"no row labelled $label in ${rows.map(_.label)}"))

  "UploadSummaryRowBuilder" must {

    "treat a type as Completed when a Ready and a stale Failed record coexist and nothing is outstanding" in {
      val rows = build(
        required = List(VAT2),
        incomplete = Nil,
        upscan = Seq(
          details(VAT2, "failed-ref", Failed, failureReason = Some(FailureDetails.unknownKey)),
          details(VAT2, "ready-ref", Ready, fileName = Some("vat2.pdf"))
        )
      )

      rows.map(r => (r.status, r.errorKey, r.fileNames, r.action.map(_.url))) mustBe Seq(
        (UploadCompleted, None, Seq("vat2.pdf"), Some(controllers.fileupload.routes.RemoveDocumentController.show("ready-ref").url))
      )
    }

    "treat InProgress records alone as Not started with no file name" in {
      val rows = build(
        required = List(VAT2),
        incomplete = List(VAT2),
        upscan = Seq(details(VAT2, "in-progress-ref", InProgress, fileName = Some("never-chosen.pdf")))
      )

      rows.map(r => (r.status, r.fileNames, r.errorKey)) mustBe Seq((UploadNotStarted, Nil, None))
    }

    "show an extra identity row with one Ready file as partly done, listing only that file" in {
      val rows = build(
        required = List(VAT51, IdentityEvidence),
        incomplete = List(ExtraIdentityEvidence),
        upscan = Seq(
          details(PrimaryIdentityEvidence, "primary-ref", Ready, fileName = Some("passport.pdf")),
          details(ExtraIdentityEvidence, "extra-ref", Ready, fileName = Some("statement.pdf")),
          details(VAT51, "vat51-ref", Ready, fileName = Some("vat51.pdf"))
        )
      )

      val extra = rowFor(rows, s"Identity evidence for $applicantName")
      (extra.status, extra.fileNames) mustBe ((UploadPartlyDone, Seq("statement.pdf")))
      extra.action.map(_.messageKey) mustBe Some("fileUpload.summary.upload")
    }

    "expand identity parents into two rows each, applicant first whatever the input order, with distinct names for each person" in {
      val rows = build(
        required = List(TransactorIdentityEvidence, IdentityEvidence),
        incomplete = List(PrimaryTransactorIdentityEvidence, ExtraTransactorIdentityEvidence, PrimaryIdentityEvidence, ExtraIdentityEvidence)
      )

      rows.map(_.label) mustBe Seq(
        s"Proof of identity for $applicantName",
        s"Identity evidence for $applicantName",
        s"Proof of identity for $transactorName",
        s"Identity evidence for $transactorName"
      )
    }

    "return None when a required identity name is missing" in {
      builder.build(List(IdentityEvidence), List(PrimaryIdentityEvidence), Nil, None, Some(transactorName)) mustBe None
      builder.build(List(TransactorIdentityEvidence), List(PrimaryTransactorIdentityEvidence), Nil, Some(applicantName), None) mustBe None
    }

    "not need a name for an identity type that is not required" in {
      builder.build(List(VAT2), List(VAT2), Nil, None, None).map(_.map(_.label)) mustBe Some(Seq("VAT2"))
    }

    "map QUARANTINE, REJECTED and any other failure to three distinct error keys" in {
      def errorKeyFor(reason: Option[String]): Option[String] =
        build(List(VAT2), List(VAT2), Seq(details(VAT2, "ref", Failed, failureReason = reason))).flatMap(_.errorKey).headOption

      List(
        errorKeyFor(Some(FailureDetails.quarantineKey)),
        errorKeyFor(Some(FailureDetails.rejectedKey)),
        errorKeyFor(Some(FailureDetails.unknownKey)),
        errorKeyFor(None)
      ) mustBe List(
        Some("fileUpload.summary.error.virus"),
        Some("fileUpload.error.InvalidFileType"),
        Some("fileUpload.summary.error.notUploaded"),
        Some("fileUpload.summary.error.notUploaded")
      )
    }

    "use the AttachmentType.map token, not toString, in the upload URL" in {
      val rows = build(List(TaxRepresentativeAuthorisation), List(TaxRepresentativeAuthorisation))

      rows.flatMap(_.action.map(_.url)) mustBe Seq(
        controllers.fileupload.routes.UploadAttachmentController.show("taxRepresentativeAuthorisation").url
      )
      rows.map(_.id) mustBe Seq("upload-row-taxRepresentativeAuthorisation")
    }

    "order form rows first in a fixed order, then identity rows, whatever the input order" in {
      val rows = build(
        required = List(IdentityEvidence, VAT5L, TransactorIdentityEvidence, TaxRepresentativeAuthorisation, VAT51, VAT2),
        incomplete = Nil
      )

      rows.map(_.label) mustBe Seq(
        "VAT2", "VAT50/51", "VAT1TR", "VAT5L",
        s"Proof of identity for $applicantName", s"Identity evidence for $applicantName",
        s"Proof of identity for $transactorName", s"Identity evidence for $transactorName"
      )
    }

    "skip attachment types it has no row for instead of throwing" in {
      builder.build(List(LetterOfAuthority, OtherAttachments, VAT2), List(VAT2), Nil, None, None).map(_.map(_.label)) mustBe Some(Seq("VAT2"))
    }

    "give a Completed Primary identity row a Remove action and a Completed Extra identity row a Change action, and Upload to a Failed identity row (R1, R2, R5)" in {
      val completed = build(
        required = List(IdentityEvidence),
        incomplete = Nil,
        upscan = Seq(
          details(PrimaryIdentityEvidence, "primary-ready-ref", Ready, fileName = Some("passport.pdf")),
          details(ExtraIdentityEvidence, "extra-ready-ref-1", Ready, fileName = Some("utility-bill.pdf")),
          details(ExtraIdentityEvidence, "extra-ready-ref-2", Ready, fileName = Some("bank-statement.pdf"))
        )
      )
      completed.map(r => (r.status, r.fileNames, r.action)) mustBe Seq(
        (
          UploadCompleted, Seq("passport.pdf"),
          Some(UploadSummaryAction("fileUpload.summary.remove", controllers.fileupload.routes.RemoveDocumentController.show("primary-ready-ref").url, s"Proof of identity for $applicantName"))
        ),
        (
          UploadCompleted, Seq("utility-bill.pdf", "bank-statement.pdf"),
          Some(UploadSummaryAction("app.common.change", controllers.fileupload.routes.UploadAttachmentController.show("extraIdentityEvidence").url, s"Identity evidence for $applicantName"))
        )
      )

      val failed = build(
        required = List(IdentityEvidence),
        incomplete = List(PrimaryIdentityEvidence, ExtraIdentityEvidence, ExtraIdentityEvidence),
        upscan = Seq(details(PrimaryIdentityEvidence, "failed-primary", Failed, failureReason = Some(FailureDetails.unknownKey)))
      )
      failed.map(r => (r.status, r.action.map(_.messageKey))) mustBe Seq(
        (UploadFailed, Some("fileUpload.summary.upload")),
        (UploadNotStarted, Some("fileUpload.summary.upload"))
      )
    }

    "give the transactor identity rows the same Remove and Change actions, pointing at the transactor records (R1, R2)" in {
      val rows = build(
        required = List(TransactorIdentityEvidence),
        incomplete = Nil,
        upscan = Seq(
          details(PrimaryTransactorIdentityEvidence, "transactor-primary-ref", Ready, fileName = Some("transactor-passport.pdf")),
          details(ExtraTransactorIdentityEvidence, "transactor-extra-ref", Ready, fileName = Some("transactor-bill.pdf"))
        )
      )

      rows.map(r => r.action.map(a => (a.messageKey, a.url, a.hiddenText))) mustBe Seq(
        Some(("fileUpload.summary.remove", controllers.fileupload.routes.RemoveDocumentController.show("transactor-primary-ref").url, s"Proof of identity for $transactorName")),
        Some(("app.common.change", controllers.fileupload.routes.UploadAttachmentController.show("extraTransactorIdentityEvidence").url, s"Identity evidence for $transactorName"))
      )
    }

    "point a Completed Primary row with two Ready records at the first record (R3)" in {
      val rows = build(
        required = List(IdentityEvidence),
        incomplete = Nil,
        upscan = Seq(
          details(PrimaryIdentityEvidence, "primary-first-ref", Ready, fileName = Some("first.pdf")),
          details(PrimaryIdentityEvidence, "primary-second-ref", Ready, fileName = Some("second.pdf")),
          details(ExtraIdentityEvidence, "extra-ref", Ready, fileName = Some("extra.pdf"))
        )
      )

      val primary = rowFor(rows, s"Proof of identity for $applicantName")
      primary.fileNames mustBe Seq("first.pdf", "second.pdf")
      primary.action.map(_.url) mustBe Some(controllers.fileupload.routes.RemoveDocumentController.show("primary-first-ref").url)
    }

    "give a Completed Primary row with no Ready record no action and a Completed Extra row with no Ready record a Change action (R4)" in {
      val rows = build(required = List(IdentityEvidence), incomplete = Nil)

      rows.map(r => (r.status, r.action.map(_.messageKey))) mustBe Seq(
        (UploadCompleted, None),
        (UploadCompleted, Some("app.common.change"))
      )
    }

    "carry the attachment type of every row (R6)" in {
      val rows = build(
        required = List(VAT2, VAT51, TaxRepresentativeAuthorisation, VAT5L, IdentityEvidence, TransactorIdentityEvidence),
        incomplete = Nil
      )

      rows.map(_.attachmentType) mustBe Seq(
        VAT2, VAT51, TaxRepresentativeAuthorisation, VAT5L,
        PrimaryIdentityEvidence, ExtraIdentityEvidence, PrimaryTransactorIdentityEvidence, ExtraTransactorIdentityEvidence
      )
    }

    "give Completed and Failed form rows a Remove action pointing at the right, distinct record references" in {
      val rows = build(
        required = List(VAT2, VAT51, VAT5L),
        incomplete = List(VAT51, VAT5L),
        upscan = Seq(
          details(VAT2, "vat2-ready-ref", Ready, fileName = Some("vat2.pdf")),
          details(VAT51, "vat51-failed-ref", Failed, failureReason = Some(FailureDetails.unknownKey)),
          details(VAT5L, "vat5l-in-progress-ref", InProgress)
        )
      )

      rows.map(r => (r.status, r.action.map(a => (a.messageKey, a.url)))) mustBe Seq(
        (UploadCompleted, Some(("fileUpload.summary.remove", controllers.fileupload.routes.RemoveDocumentController.show("vat2-ready-ref").url))),
        (UploadFailed, Some(("fileUpload.summary.remove", controllers.fileupload.routes.RemoveDocumentController.show("vat51-failed-ref").url))),
        (UploadNotStarted, Some(("fileUpload.summary.upload", controllers.fileupload.routes.UploadAttachmentController.show("VAT5L").url)))
      )
    }

    "give a Completed VAT5L row a Change action to the uploaded VAT5L documents page, and a Failed VAT5L row a Remove action" in {
      val completed = build(
        required = List(VAT2, VAT5L),
        incomplete = Nil,
        upscan = Seq(
          details(VAT2, "vat2-ready-ref", Ready, fileName = Some("vat2.pdf")),
          details(VAT5L, "vat5l-ready-ref", Ready, fileName = Some("vat5l.pdf"))
        )
      )
      val failed = build(
        required = List(VAT5L),
        incomplete = List(VAT5L),
        upscan = Seq(details(VAT5L, "vat5l-failed-ref", Failed, failureReason = Some(FailureDetails.unknownKey)))
      )

      completed.map(r => (r.status, r.action.map(a => (a.messageKey, a.url, a.hiddenText)))) mustBe Seq(
        (UploadCompleted, Some(("fileUpload.summary.remove", controllers.fileupload.routes.RemoveDocumentController.show("vat2-ready-ref").url, "VAT2"))),
        (UploadCompleted, Some(("app.common.change", controllers.fileupload.routes.UploadedVat5LDocumentsController.show.url, "VAT5L")))
      )
      failed.map(r => (r.status, r.action.map(a => (a.messageKey, a.url)))) mustBe Seq(
        (UploadFailed, Some(("fileUpload.summary.remove", controllers.fileupload.routes.RemoveDocumentController.show("vat5l-failed-ref").url)))
      )
    }

    "keep a user-supplied file name verbatim for the view to escape" in {
      val rows = build(List(VAT2), Nil, Seq(details(VAT2, "ref", Ready, fileName = Some("<b>x</b>.pdf"))))

      rows.flatMap(_.fileNames) mustBe Seq("<b>x</b>.pdf")
    }
  }
}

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

package views.attachments

import org.jsoup.Jsoup
import org.jsoup.nodes.{Document, Element}
import models.api._
import viewmodels._
import views.VatRegViewSpec
import views.html.attachments.UploadDocumentsNewJourney

import scala.jdk.CollectionConverters._

class UploadSummaryViewSpec extends VatRegViewSpec {

  val view: UploadDocumentsNewJourney = app.injector.instanceOf[UploadDocumentsNewJourney]

  val notStartedRow: UploadSummaryRow = UploadSummaryRow(
    id = "upload-row-VAT2", attachmentType = VAT2, label = "VAT2", fileNames = Nil, status = UploadNotStarted, errorKey = None,
    action = Some(UploadSummaryAction("fileUpload.summary.upload", "/upload/VAT2", "VAT2")))
  val completedRow: UploadSummaryRow = UploadSummaryRow(
    id = "upload-row-VAT51", attachmentType = VAT51, label = "VAT50/51", fileNames = Seq("vat51.pdf"), status = UploadCompleted, errorKey = None,
    action = Some(UploadSummaryAction("fileUpload.summary.remove", "/remove/ref51", "VAT50/51")))
  val failedRow: UploadSummaryRow = UploadSummaryRow(
    id = "upload-row-taxRepresentativeAuthorisation", attachmentType = TaxRepresentativeAuthorisation, label = "VAT1TR", fileNames = Nil, status = UploadFailed,
    errorKey = Some("fileUpload.summary.error.virus"),
    action = Some(UploadSummaryAction("fileUpload.summary.remove", "/remove/ref1tr", "VAT1TR")))
  val partlyDoneRow: UploadSummaryRow = UploadSummaryRow(
    id = "upload-row-extraIdentityEvidence", attachmentType = ExtraIdentityEvidence, label = "Identity evidence for Alice", fileNames = Seq("a.pdf", "b.pdf"),
    status = UploadPartlyDone, errorKey = None,
    action = Some(UploadSummaryAction("fileUpload.summary.upload", "/upload/extra", "Identity evidence for Alice")))
  val completedIdentityRow: UploadSummaryRow = UploadSummaryRow(
    id = "upload-row-extraTransactorIdentityEvidence", attachmentType = ExtraTransactorIdentityEvidence,
    label = "Identity evidence for Tom", fileNames = Seq("bill.pdf", "statement.pdf"),
    status = UploadCompleted, errorKey = None,
    action = Some(UploadSummaryAction("app.common.change", "/upload/extraTransactor", "Identity evidence for Tom")))

  val mixedRows: Seq[UploadSummaryRow] = Seq(notStartedRow, completedRow, failedRow, partlyDoneRow, completedIdentityRow)

  def render(rows: Seq[UploadSummaryRow]): Document = Jsoup.parse(view(rows).body)

  case class RenderedRow(id: String, key: String, files: List[String], tag: String, tagClasses: Set[String], actions: List[(String, String)])

  def renderedRows(doc: Document): List[RenderedRow] =
    doc.select("dl.govuk-summary-list > div.govuk-summary-list__row").asScala.toList.map { row =>
      val values = row.select("dd.govuk-summary-list__value").asScala.toList
      val tagElements = row.select("strong.govuk-tag").asScala.toList
      RenderedRow(
        id = row.id,
        key = row.select("dt.govuk-summary-list__key").text,
        files = values.flatMap(_.select("p.govuk-body").asScala.toList.map(_.text)),
        tag = tagElements.map(_.text).mkString,
        tagClasses = tagElements.flatMap(_.classNames.asScala).toSet,
        actions = row.select("dd.govuk-summary-list__actions a").asScala.toList.map((a: Element) => (a.text, a.attr("href")))
      )
    }

  "The upload summary page" must {
    implicit val doc: Document = render(mixedRows)

    "have a back link" in new ViewSetup {
      doc.hasBackLink mustBe true
    }

    "have the heading, paragraph and inset text" in new ViewSetup {
      doc.heading mustBe Some("Upload your documents")
      doc.para(1) mustBe Some("These are the documents you need to upload for your VAT registration.")
      doc.panelIndent(1) mustBe Some("Once you have started uploading your documents you have 6 days to submit your application, or you will need to upload your documents again.")
    }

    "render one row per attachment with label, files, tag and action in the right cells" in {
      renderedRows(doc).map(r => (r.id, r.key, r.files, r.tag, r.actions)) mustBe List(
        ("upload-row-VAT2", "VAT2", Nil, "Not started", List(("Upload VAT2", "/upload/VAT2"))),
        ("upload-row-VAT51", "VAT50/51", List("vat51.pdf"), "Completed", List(("Remove VAT50/51", "/remove/ref51"))),
        ("upload-row-taxRepresentativeAuthorisation", "VAT1TR Error: The selected file contains a virus", Nil, "Not uploaded", List(("Remove VAT1TR", "/remove/ref1tr"))),
        ("upload-row-extraIdentityEvidence", "Identity evidence for Alice", List("a.pdf", "b.pdf"), "In progress", List(("Upload Identity evidence for Alice", "/upload/extra"))),
        ("upload-row-extraTransactorIdentityEvidence", "Identity evidence for Tom", List("bill.pdf", "statement.pdf"), "Completed",
          List(("Change Identity evidence for Tom", "/upload/extraTransactor")))
      )
    }

    "colour each status tag" in {
      renderedRows(doc).map(r => r.tagClasses.filter(_.startsWith("govuk-tag--"))) mustBe List(
        Set("govuk-tag--grey"), Set("govuk-tag--blue"), Set("govuk-tag--red"), Set("govuk-tag--yellow"), Set("govuk-tag--blue")
      )
    }

    "show an error summary linking to each failed row, a translated error under the row and an error title prefix" in new ViewSetup {
      doc.errorSummaryLinks mustBe List(Link("The selected file contains a virus", "#upload-row-taxRepresentativeAuthorisation-action"))
      doc.select("#upload-row-taxRepresentativeAuthorisation-action").text mustBe "Remove VAT1TR"
      doc.select(".govuk-error-summary__title").text mustBe "There is a problem"
      doc.select("dl .govuk-error-message").asScala.toList.map(_.text) mustBe List("Error: The selected file contains a virus")
      doc.title must startWith("Error: Upload your documents")
    }

    "not show an error summary or title prefix when nothing failed" in new ViewSetup {
      val noFailure: Document = render(Seq(notStartedRow, completedRow))
      noFailure.hasErrorSummary mustBe false
      noFailure.select(".govuk-error-message").size mustBe 0
      noFailure.title must startWith("Upload your documents")
    }

    "disable Continue and show the save button while something is incomplete" in new ViewSetup {
      doc.select("form[action$=summary-continue] button.govuk-button").asScala.toList.map(b => (b.text, b.hasAttr("disabled"), b.attr("aria-disabled"))) mustBe
        List(("Continue", true, "true"))
      doc.select("#save-and-continue").asScala.toList.map(_.text) mustBe List("Save and come back later")
    }

    "enable Continue and hide the save button when every row is complete" in new ViewSetup {
      val complete: Document = render(Seq(completedRow, completedIdentityRow))
      complete.select("form[action$=summary-continue] button.govuk-button").asScala.toList.map(b => (b.text, b.hasAttr("disabled"))) mustBe
        List(("Continue", false))
      complete.select("#save-and-continue").size mustBe 0
    }

    "use the three-quarters column and not the default two-thirds column" in new ViewSetup {
      doc.select(".govuk-grid-column-three-quarters dl.govuk-summary-list").size mustBe 1
      doc.select(".govuk-grid-column-two-thirds").size mustBe 0
    }

    "escape file names and person names" in new ViewSetup {
      val hostile: Document = render(Seq(
        completedRow.copy(fileNames = Seq("<b>x</b>.pdf"), label = "Proof of identity for <i>Eve</i>")
      ))
      hostile.select("dl b").size mustBe 0
      hostile.select("dl i").size mustBe 0
      renderedRows(hostile).map(r => (r.key, r.files)) mustBe List(("Proof of identity for <i>Eve</i>", List("<b>x</b>.pdf")))

      val hostileFailed: Document = render(Seq(failedRow.copy(label = "Identity evidence for <u>Ann</u>")))
      hostileFailed.select("dl u").size mustBe 0
      renderedRows(hostileFailed).map(_.key) mustBe List("Identity evidence for <u>Ann</u> Error: The selected file contains a virus")
    }
  }

  "The upload summary page in Welsh" must {
    "resolve every message key it renders" in {
      val welshDoc = Jsoup.parse(view(mixedRows)(request, welshMessages, appConfig).body)
      val text = welshDoc.body.text
      val unresolved = List(
        "fileUpload.summary.", "tasklist.", "app.common.", "vRSNewAttachmentsJourney.", "fileUpload.error.", "error.browser.title.prefix"
      ).filter(text.contains)

      unresolved mustBe Nil
      renderedRows(welshDoc).map(_.tag) mustBe List("Heb ddechrau", "Wedi cwblhau", "Heb ei uwchlwytho", "Ar waith", "Wedi cwblhau")
      renderedRows(welshDoc).flatMap(_.actions.map(_._1)) mustBe List(
        "Uwchlwytho VAT2", "Tynnu VAT50/51", "Tynnu VAT1TR", "Uwchlwytho Identity evidence for Alice", "Newid Identity evidence for Tom"
      )
      welshDoc.select("form[action$=summary-continue] button.govuk-button").text mustBe "Yn eich blaen"
      welshDoc.select("h1").text mustBe "Uwchlwytho’ch dogfennau"
      welshDoc.select(".govuk-inset-text").text mustBe "Unwaith i chi ddechrau uwchlwytho’ch dogfennau, bydd gennych hyd at 6 diwrnod i gyflwyno’ch cais. Bydd angen i chi uwchlwytho’ch dogfennau eto os byddwch yn methu’r dyddiad cau hwn."
    }
  }
}

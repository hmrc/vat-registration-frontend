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
import org.jsoup.Jsoup
import org.jsoup.nodes.{Document, Element}
import play.api.i18n.{Lang, Messages, MessagesApi, MessagesImpl}
import testHelpers.VatRegSpec

import java.time.LocalDateTime
import scala.jdk.CollectionConverters._

class AdditionalDocumentsSummaryBuilderSpec extends VatRegSpec {

  implicit val messages: Messages = app.injector.instanceOf[MessagesApi].preferred(Seq(Lang("en")))
  val welshMessages: Messages = MessagesImpl(Lang("cy"), app.injector.instanceOf[MessagesApi])

  val builder: AdditionalDocumentsSummaryBuilder = app.injector.instanceOf[AdditionalDocumentsSummaryBuilder]
  val rowBuilder = new UploadSummaryRowBuilder

  val applicantName = "Alice Applicant"
  val transactorName = "Tom Transactor"

  def ready(attachmentType: AttachmentType, reference: String, fileName: String): UpscanDetails =
    UpscanDetails(
      attachmentType = attachmentType,
      reference = reference,
      fileStatus = Ready,
      uploadDetails = Some(UploadDetails(fileName, "application/pdf", LocalDateTime.of(2026, 1, 1, 0, 0), "checksum", 1))
    )

  def rows(required: List[AttachmentType], upscan: Seq[UpscanDetails]): Seq[UploadSummaryRow] =
    rowBuilder.build(required, Nil, upscan, Some(applicantName), Some(transactorName)).getOrElse(fail("expected rows"))

  def render(method: AttachmentMethod, uploadRows: Seq[UploadSummaryRow], msgs: Messages = messages): Document =
    Jsoup.parse(builder.build(method, uploadRows)(msgs).body)

  def rowWithChangeLink(doc: Document, hrefSuffix: String): Element = {
    val link = doc.select("a[href$=\"" + hrefSuffix + "\"]")
    link.size mustBe 1
    link.first().closest(".govuk-summary-list__row")
  }

  val sourceQuery = "?source=check-your-answers"
  def uploadSummaryHref(token: String): String = s"/register-for-vat/upload-summary$sourceQuery#upload-row-$token"
  def identityEvidenceHref(token: String): String = s"/register-for-vat/upload-summary/upload/$token$sourceQuery"

  def keyOf(row: Element): String = row.select(".govuk-summary-list__key").text
  def valueOf(row: Element): String = row.select(".govuk-summary-list__value").text
  def hiddenTextOf(row: Element): String = row.select(".govuk-summary-list__actions .govuk-visually-hidden").text
  def linkTextOf(row: Element): String = row.select(".govuk-summary-list__actions a").first().ownText

  val fullRequired: List[AttachmentType] = List(VAT2, VAT51, TaxRepresentativeAuthorisation, VAT5L, IdentityEvidence)
  val fullUpscan: Seq[UpscanDetails] = Seq(
    ready(VAT2, "ref-vat2", "vat2-file.pdf"),
    ready(VAT51, "ref-vat51", "vat51-file.pdf"),
    ready(TaxRepresentativeAuthorisation, "ref-vat1tr", "vat1tr-file.pdf"),
    ready(VAT5L, "ref-vat5l", "vat5l-file.pdf"),
    ready(PrimaryIdentityEvidence, "ref-primary", "primary-id.pdf"),
    ready(ExtraIdentityEvidence, "ref-extra", "extra-id.pdf")
  )

  "AdditionalDocumentsSummaryBuilder" must {

    "render only the method row, changing via the attachment method page, for Post (A3)" in {
      val doc = render(Post, rows(fullRequired, fullUpscan))

      doc.select(".govuk-summary-list__row").size mustBe 1
      val methodRow = rowWithChangeLink(doc, "/attachment-method")
      keyOf(methodRow) mustBe "Method of submission"
      valueOf(methodRow) mustBe "Post"
      doc.select("h3").size mustBe 0
      doc.select("a[href*=upload-summary]").size mustBe 0
    }

    "render the method row, the uploaded documents heading and one row per document for Upload (A4)" in {
      val doc = render(Upload, rows(fullRequired, fullUpscan))

      val methodRow = rowWithChangeLink(doc, s"/post-documents-change$sourceQuery")
      keyOf(methodRow) mustBe "Method of submission"
      valueOf(methodRow) mustBe "Upload"
      doc.select("h3").eachText().asScala.toList mustBe List("Uploaded documents")

      val expected = List(
        ("VAT2", "vat2-file.pdf"),
        ("VAT51", "vat51-file.pdf"),
        ("taxRepresentativeAuthorisation", "vat1tr-file.pdf"),
        ("VAT5L", "vat5l-file.pdf"),
        ("primaryIdentityEvidence", "primary-id.pdf"),
        ("extraIdentityEvidence", "extra-id.pdf")
      )

      val documentRows = doc.select("a[href*=upload-summary]").asScala.toList.map(_.closest(".govuk-summary-list__row"))
      documentRows.map(valueOf) mustBe expected.map(_._2)

      expected.foreach { case (token, fileName) =>
        val href = if (token == "extraIdentityEvidence") identityEvidenceHref(token) else uploadSummaryHref(token)
        val row = rowWithChangeLink(doc, href)
        valueOf(row) mustBe fileName
        linkTextOf(row) mustBe "Change"
        hiddenTextOf(row) mustBe keyOf(row)
        row.select("a").attr("href") mustBe href
      }

      keyOf(rowWithChangeLink(doc, uploadSummaryHref("primaryIdentityEvidence"))) mustBe s"Proof of identity for $applicantName"
      keyOf(rowWithChangeLink(doc, identityEvidenceHref("extraIdentityEvidence"))) mustBe s"Identity evidence for $applicantName"
    }

    "link every non-Extra document row to Upload your documents at its row and every Extra row to its identity evidence page, each carrying the source marker (L1, L2)" in {
      val doc = render(Upload, rows(
        List(VAT2, VAT51, TaxRepresentativeAuthorisation, VAT5L, IdentityEvidence, TransactorIdentityEvidence),
        Seq(
          ready(VAT2, "r1", "a.pdf"), ready(VAT51, "r2", "b.pdf"), ready(TaxRepresentativeAuthorisation, "r3", "c.pdf"),
          ready(VAT5L, "r4", "d.pdf"), ready(PrimaryIdentityEvidence, "r5", "e.pdf"), ready(ExtraIdentityEvidence, "r6", "f.pdf"),
          ready(PrimaryTransactorIdentityEvidence, "r7", "g.pdf"), ready(ExtraTransactorIdentityEvidence, "r8", "h.pdf")
        )
      ))

      doc.select(".govuk-summary-list__actions a").asScala.toList.map(_.attr("href")).drop(1) mustBe List(
        uploadSummaryHref("VAT2"),
        uploadSummaryHref("VAT51"),
        uploadSummaryHref("taxRepresentativeAuthorisation"),
        uploadSummaryHref("VAT5L"),
        uploadSummaryHref("primaryIdentityEvidence"),
        identityEvidenceHref("extraIdentityEvidence"),
        uploadSummaryHref("primaryTransactorIdentityEvidence"),
        identityEvidenceHref("extraTransactorIdentityEvidence")
      )
    }

    "carry the source marker on the Upload method link only (L3, W22)" in {
      val upload = render(Upload, rows(List(VAT2), Seq(ready(VAT2, "ref-vat2", "vat2-file.pdf"))))
      val post = render(Post, Nil)

      upload.select(".govuk-summary-list__actions a").attr("href") mustBe "/register-for-vat/post-documents-change?source=check-your-answers"
      post.select(".govuk-summary-list__actions a").attr("href") mustBe "/register-for-vat/attachment-method"
    }

    "render every file name of a document in its own paragraph in upload order (A6)" in {
      val doc = render(Upload, rows(
        List(IdentityEvidence),
        Seq(ready(PrimaryIdentityEvidence, "ref-p", "primary.pdf"),
          ready(ExtraIdentityEvidence, "ref-e1", "extra-one.pdf"),
          ready(ExtraIdentityEvidence, "ref-e2", "extra-two.pdf"))
      ))

      val row = rowWithChangeLink(doc, identityEvidenceHref("extraIdentityEvidence"))
      row.select(".govuk-summary-list__value p.govuk-body").eachText().asScala.toList mustBe List("extra-one.pdf", "extra-two.pdf")
    }

    "escape file names (A7)" in {
      val doc = render(Upload, rows(List(VAT2), Seq(ready(VAT2, "ref-vat2", "<script>a&b.pdf"))))

      doc.select("script").size mustBe 0
      valueOf(rowWithChangeLink(doc, uploadSummaryHref("VAT2"))) mustBe "<script>a&b.pdf"
    }

    "render the method row only when there are no document rows for Upload (A9)" in {
      val doc = render(Upload, rows(List(Attachment1614a), Nil))

      doc.select(".govuk-summary-list__row").size mustBe 1
      valueOf(rowWithChangeLink(doc, s"/post-documents-change$sourceQuery")) mustBe "Upload"
      doc.select("h3").size mustBe 0
      doc.select(".govuk-summary-list").size mustBe 1
    }

    "show only Ready file names when other states exist (A18)" in {
      val upscan = Seq(
        UpscanDetails(VAT2, "ref-progress", fileStatus = InProgress),
        UpscanDetails(VAT2, "ref-failed", fileStatus = Failed, failureDetails = Some(FailureDetails(FailureDetails.rejectedKey, "bad"))),
        ready(VAT2, "ref-ready", "the-ready-file.pdf")
      )
      val doc = render(Upload, rows(List(VAT2), upscan))

      valueOf(rowWithChangeLink(doc, uploadSummaryHref("VAT2"))) mustBe "the-ready-file.pdf"
    }

    "render the Welsh content (A17)" in {
      val upload = render(Upload, rows(List(VAT2), Seq(ready(VAT2, "ref-vat2", "vat2-file.pdf"))), welshMessages)
      val methodRow = rowWithChangeLink(upload, s"/post-documents-change$sourceQuery")
      keyOf(methodRow) mustBe "Dull o gyflwyno"
      valueOf(methodRow) mustBe "Uwchlwytho"
      linkTextOf(methodRow) mustBe "Newid"
      upload.select("h3").eachText().asScala.toList mustBe List("Dogfennau wedi’u huwchlwytho")
      linkTextOf(rowWithChangeLink(upload, uploadSummaryHref("VAT2"))) mustBe "Newid"

      val post = render(Post, Nil, welshMessages)
      valueOf(rowWithChangeLink(post, "/attachment-method")) mustBe "TODO-WELSH-PLACEHOLDER"
    }
  }
}

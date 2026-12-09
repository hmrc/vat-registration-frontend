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

package views.fileupload

import models.external.upscan.{Ready, UploadDetails, UpscanDetails, UpscanResponse}
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import play.twirl.api.Html
import views.VatRegViewSpec
import views.html.fileupload.UploadIdentityEvidence

import java.time.LocalDateTime
import scala.jdk.CollectionConverters._

class UploadIdentityEvidenceViewSpec extends VatRegViewSpec {

  val uploadIdentityEvidencePage: UploadIdentityEvidence = app.injector.instanceOf[UploadIdentityEvidence]
  val testReference = "testReference"
  val testHref = "testHref"
  val testUpscanResponse: UpscanResponse = UpscanResponse(testReference, testHref, Map("testField1" -> "test1", "testField2" -> "test2"))

  def readyFile(reference: String, fileName: String): UpscanDetails =
    UpscanDetails(
      attachmentType = models.api.ExtraIdentityEvidence,
      reference = reference,
      fileStatus = Ready,
      uploadDetails = Some(UploadDetails(fileName, "application/pdf", LocalDateTime.of(2026, 1, 1, 0, 0), "checksum", 1))
    )

  case class RenderedFile(fileName: String, itemLabel: String, tag: String, removeHref: String, removeText: String, removeHiddenText: String)

  def renderedFiles(doc: Document): List[RenderedFile] =
    doc.select("#uploaded-files .govuk-summary-list__row").asScala.toList.map { row =>
      val values = row.select("dd.govuk-summary-list__value").asScala.toList
      RenderedFile(
        fileName = row.select("dt.govuk-summary-list__key").text,
        itemLabel = values.headOption.map(_.text).getOrElse(""),
        tag = row.select("strong.govuk-tag").text,
        removeHref = row.select("dd.govuk-summary-list__actions a").attr("href"),
        removeText = row.select("dd.govuk-summary-list__actions a").asScala.toList.map(_.ownText).mkString,
        removeHiddenText = row.select("dd.govuk-summary-list__actions .govuk-visually-hidden").text
      )
    }

  val firstFile: UpscanDetails = readyFile("first-file-ref", "first-utility-bill.pdf")
  val secondFile: UpscanDetails = readyFile("second-file-ref", "second-bank-statement.pdf")
  val thirdFile: UpscanDetails = readyFile("third-file-ref", "third-lease.pdf")

  object ExpectedContent {
    val testName = "Test Name"
    val heading = s"Upload $testName’s identity evidence"
    val title = s"$heading - Register for VAT - GOV.UK"
    val fallbackHeading = "Upload a document"
    val fallbackTitle = s"$fallbackHeading - Register for VAT - GOV.UK"
    val para1 = "You need to upload 2 of the following:"
    val bullets = List(
      "your birth certificate",
      "a lease or rental agreement",
      "your work permit or visa",
      "a recent utility bill",
      "a recent mortgage statement",
      "a recent bank statement",
      "a recent credit card statement",
      "any documents from the Department for Work and Pensions that confirms your entitlement to benefits"
    )
    val para2 = "Your documents should be dated within the last 3 months, where possible."
    val fileTypeHint = "The file must be a JPG, BMP, PNG, PDF, DOC, DOCX, XLS, XLSX, GIF or TXT."
    val zeroUploaded = "0 of 2 files uploaded"
    val oneUploaded = "1 of 2 files uploaded"
    val labelFirst = "First item of evidence"
    val labelSecond = "Second item of evidence"
    val continue = "Continue"
    val fileUploadError = "Error: The selected file must be smaller than 10MB"
    val genericFileUploadError = "Error: The selected file could not be uploaded"
  }

  "The Upload Identity Evidence Page with a name and no files uploaded" must {
    lazy val view: Html = uploadIdentityEvidencePage(Some(testUpscanResponse), Some(ExpectedContent.testName), 0, Nil, None)
    implicit val doc: Document = Jsoup.parse(view.body)

    "have a back link" in new ViewSetup {
      doc.hasBackLink mustBe true
    }

    "have the correct heading" in new ViewSetup {
      doc.heading mustBe Some(ExpectedContent.heading)
    }

    "have the correct title" in new ViewSetup {
      doc.title mustBe ExpectedContent.title
    }

    "have the correct introduction" in new ViewSetup {
      doc.para(1) mustBe Some(ExpectedContent.para1)
    }

    "embolden only the number of files to upload and the uploaded count" in new ViewSetup {
      doc.select("main p strong").eachText().asScala.toList mustBe List("upload 2", ExpectedContent.zeroUploaded)
    }

    "have the correct bullet list" in new ViewSetup {
      doc.unorderedList(1) mustBe ExpectedContent.bullets
    }

    "have the correct date guidance" in new ViewSetup {
      doc.para(2) mustBe Some(ExpectedContent.para2)
    }

    "have the file type inset text" in new ViewSetup {
      doc.panelIndent(1) mustBe Some(ExpectedContent.fileTypeHint)
    }

    "have the uploaded count in a polite live region" in new ViewSetup {
      doc.select("p[aria-live=polite] strong").text() mustBe ExpectedContent.zeroUploaded
    }

    "have the label for the first item of evidence" in new ViewSetup {
      doc.select("main label.govuk-label").text() mustBe ExpectedContent.labelFirst
    }

    "have the drop zone file upload with the correct text" in new ViewSetup {
      val dropZone = doc.select("main .govuk-file-upload-wrapper[data-module=govuk-file-upload]")

      dropZone.size mustBe 1
      dropZone.attr("data-i18n.choose-files-button") mustBe "Choose file"
      dropZone.attr("data-i18n.drop-instruction") mustBe "or drop file"
      dropZone.attr("data-i18n.no-file-chosen") mustBe "No file chosen"
      dropZone.attr("data-i18n.entered-drop-zone") mustBe "Entered drop zone"
      dropZone.attr("data-i18n.left-drop-zone") mustBe "Left drop zone"
    }

    "have a single file input that upscan can read, limited to the accepted file types" in new ViewSetup {
      val fileInputs = doc.select("main input[type=file]")

      fileInputs.size mustBe 1
      fileInputs.attr("id") mustBe "file-upload-1"
      fileInputs.attr("name") mustBe "file"
      fileInputs.attr("accept") mustBe ".pdf,.doc,.docx,.xls,.xlsx,.bmp,.gif,.png,.jpeg,.jpg,.txt"
    }

    "have the correct submit button" in new ViewSetup {
      doc.submitButton mustBe Some(ExpectedContent.continue)
    }

    "include the upscan fields as hidden inputs" in new ViewSetup {
      doc.select("input[type=hidden][name=testField1]").attr("value") mustBe "test1"
      doc.select("input[type=hidden][name=testField2]").attr("value") mustBe "test2"
    }

    "post the form to the upscan href as multipart" in new ViewSetup {
      doc.select("form").attr("action") mustBe testHref
      doc.select("form").attr("enctype") mustBe "multipart/form-data"
    }

    "not have an error summary" in new ViewSetup {
      doc.hasErrorSummary mustBe false
    }
  }

  "The Upload Identity Evidence Page with one file already uploaded" must {
    lazy val view: Html = uploadIdentityEvidencePage(Some(testUpscanResponse), Some(ExpectedContent.testName), 1, Nil, None)
    implicit val doc: Document = Jsoup.parse(view.body)

    "show one of two files uploaded" in new ViewSetup {
      doc.select("p[aria-live=polite] strong").text() mustBe ExpectedContent.oneUploaded
    }

    "have the label for the second item of evidence" in new ViewSetup {
      doc.select("main label.govuk-label").text() mustBe ExpectedContent.labelSecond
    }
  }

  "The Upload Identity Evidence Page without a name" must {
    lazy val view: Html = uploadIdentityEvidencePage(Some(testUpscanResponse), None, 0, Nil, None)
    implicit val doc: Document = Jsoup.parse(view.body)

    "fall back to the generic heading" in new ViewSetup {
      doc.heading mustBe Some(ExpectedContent.fallbackHeading)
    }

    "fall back to the generic title" in new ViewSetup {
      doc.title mustBe ExpectedContent.fallbackTitle
    }
  }

  "The Upload Identity Evidence Page with a name containing HTML" must {
    val unsafeName = "<script>alert(1)</script> O’Neil"
    lazy val view: Html = uploadIdentityEvidencePage(Some(testUpscanResponse), Some(unsafeName), 0, Nil, None)
    implicit val doc: Document = Jsoup.parse(view.body)

    "show the name as text in the heading" in new ViewSetup {
      doc.heading mustBe Some(s"Upload $unsafeName’s identity evidence")
    }

    "not render the name as markup anywhere on the page" in new ViewSetup {
      doc.select("h1 script").size mustBe 0
      doc.select("title script").size mustBe 0
      view.body must not include "<script>alert(1)</script>"
    }
  }

  "The Upload Identity Evidence Page with error response from upscan" must {
    lazy val view: Html = uploadIdentityEvidencePage(Some(testUpscanResponse), Some(ExpectedContent.testName), 0, Nil, Some("EntityTooLarge"))
    implicit val doc: Document = Jsoup.parse(view.body)

    "have a correct error message" in new ViewSetup {
      doc.select(".govuk-error-message").text() mustBe ExpectedContent.fileUploadError
    }

    "have a correct error summary link" in new ViewSetup {
      doc.errorSummaryLinks mustBe List(Link(ExpectedContent.fileUploadError.stripPrefix("Error: "), "#file-upload-1"))
    }
  }

  "The Upload Identity Evidence Page with an unrecognised error code from upscan" must {
    lazy val view: Html = uploadIdentityEvidencePage(Some(testUpscanResponse), Some(ExpectedContent.testName), 0, Nil, Some("InternalError"))
    implicit val doc: Document = Jsoup.parse(view.body)

    "have the generic error message" in new ViewSetup {
      doc.select(".govuk-error-message").text() mustBe ExpectedContent.genericFileUploadError
    }

    "have a correct error summary link to the file upload field" in new ViewSetup {
      doc.errorSummaryLinks mustBe List(Link(ExpectedContent.genericFileUploadError.stripPrefix("Error: "), "#file-upload-1"))
    }
  }

  "The Upload Identity Evidence Page in Welsh with one file already uploaded" must {
    lazy val view: Html = uploadIdentityEvidencePage(Some(testUpscanResponse), Some(ExpectedContent.testName), 1, Nil, None)(request, welshMessages, appConfig)
    implicit val doc: Document = Jsoup.parse(view.body)

    "have the Welsh uploaded count and label for the second item of evidence" in new ViewSetup {
      doc.select("p[aria-live=polite] strong").text() mustBe "1 o 2 ffeil wedi’u huwchlwytho"
      doc.select("main label.govuk-label").text() mustBe "Ail eitem o dystiolaeth"
    }
  }

  "The Upload Identity Evidence Page in Welsh" must {
    lazy val view: Html = uploadIdentityEvidencePage(Some(testUpscanResponse), Some(ExpectedContent.testName), 0, Nil, None)(request, welshMessages, appConfig)
    implicit val doc: Document = Jsoup.parse(view.body)

    "have the Welsh heading and title with the name" in new ViewSetup {
      doc.heading mustBe Some(s"Uwchlwytho tystiolaeth sy’n profi pwy yw ${ExpectedContent.testName}")
      doc.title mustBe s"Uwchlwytho tystiolaeth sy’n profi pwy yw ${ExpectedContent.testName} - Cofrestru ar gyfer TAW - GOV.UK"
    }

    "have the Welsh introduction" in new ViewSetup {
      doc.para(1) mustBe Some("Mae angen i chi uwchlwytho 2 o’r canlynol:")
    }

    "have the Welsh uploaded count and label for the first item of evidence" in new ViewSetup {
      doc.select("p[aria-live=polite] strong").text() mustBe "0 o 2 ffeil wedi’u huwchlwytho"
      doc.select("main label.govuk-label").text() mustBe "Eitem gyntaf o dystiolaeth"
    }

    "have the Welsh bullet list" in new ViewSetup {
      doc.unorderedList(1) mustBe List(
        "eich tystysgrif geni",
        "prydles neu gytundeb rhentu",
        "eich trwydded waith neu’ch fisa",
        "bil cyfleustodau diweddar",
        "datganiad morgais diweddar",
        "cyfriflen banc ddiweddar",
        "datganiad cerdyn credyd diweddar",
        "unrhyw ddogfennau gan yr Adran Gwaith a Phensiynau sy’n cadarnhau’ch hawl i fudd-daliadau"
      )
    }

    "have the Welsh date guidance" in new ViewSetup {
      doc.para(2) mustBe Some("Dylai’ch dogfennau fod wedi’u dyddio o fewn y 3 mis diwethaf, lle bo hynny’n bosibl.")
    }

    "have the Welsh file type inset text" in new ViewSetup {
      doc.panelIndent(1) mustBe Some("Mae’n rhaid i’r ffeil fod ar ffurf JPG, BMP, PNG, PDF, DOC, DOCX, XLS, XLSX, GIF neu TXT.")
    }

    "have the Welsh drop zone text from the HMRC design system file upload pattern" in new ViewSetup {
      val dropZone = doc.select("main .govuk-file-upload-wrapper")

      dropZone.attr("data-i18n.choose-files-button") mustBe "Dewis ffeil"
      dropZone.attr("data-i18n.drop-instruction") mustBe "neu ollwng ffeil"
      dropZone.attr("data-i18n.no-file-chosen") mustBe "Dim ffeil wedi’i dewis"
      dropZone.attr("data-i18n.entered-drop-zone") mustBe "Yn y man gollwng"
      dropZone.attr("data-i18n.left-drop-zone") mustBe "Wedi gadael y man gollwng"
    }

    "have the correct Welsh submit button" in new ViewSetup {
      doc.submitButton mustBe Some("Yn eich blaen")
    }
  }

  "The Upload Identity Evidence Page with one file uploaded and one to go (I3)" must {
    lazy val view: Html = uploadIdentityEvidencePage(Some(testUpscanResponse), Some(ExpectedContent.testName), 1, Seq(firstFile), None)
    implicit val doc: Document = Jsoup.parse(view.body)

    "list the uploaded file as the first item of evidence, above the count, with an Uploaded tag and a Remove link to that reference" in new ViewSetup {
      renderedFiles(doc) mustBe List(RenderedFile(
        "first-utility-bill.pdf", ExpectedContent.labelFirst, "Uploaded",
        controllers.fileupload.routes.RemoveDocumentController.show("first-file-ref").url, "Remove", "first-utility-bill.pdf"
      ))
      doc.select("#uploaded-files + p strong").text mustBe ExpectedContent.oneUploaded
    }

    "keep the upload form, labelled for the second item of evidence" in new ViewSetup {
      doc.select("main input[type=file]").size mustBe 1
      doc.select("main label.govuk-label").text() mustBe ExpectedContent.labelSecond
      doc.select("form").attr("action") mustBe testHref
    }
  }

  "The Upload Identity Evidence Page with no files uploaded (I4)" must {
    lazy val view: Html = uploadIdentityEvidencePage(Some(testUpscanResponse), Some(ExpectedContent.testName), 0, Nil, None)
    implicit val doc: Document = Jsoup.parse(view.body)

    "not show a file list" in new ViewSetup {
      doc.select("#uploaded-files").size mustBe 0
      doc.select("main input[type=file]").size mustBe 1
    }
  }

  "The Upload Identity Evidence Page with both files uploaded (I1)" must {
    lazy val view: Html = uploadIdentityEvidencePage(None, Some(ExpectedContent.testName), 2, Seq(firstFile, secondFile), None)
    implicit val doc: Document = Jsoup.parse(view.body)

    "list each file with its own item label, tag and Remove link" in new ViewSetup {
      renderedFiles(doc) mustBe List(
        RenderedFile(
          "first-utility-bill.pdf", ExpectedContent.labelFirst, "Uploaded",
          controllers.fileupload.routes.RemoveDocumentController.show("first-file-ref").url, "Remove", "first-utility-bill.pdf"
        ),
        RenderedFile(
          "second-bank-statement.pdf", ExpectedContent.labelSecond, "Uploaded",
          controllers.fileupload.routes.RemoveDocumentController.show("second-file-ref").url, "Remove", "second-bank-statement.pdf"
        )
      )
    }

    "show the tags in green" in new ViewSetup {
      doc.select("#uploaded-files strong.govuk-tag").asScala.toList.map(_.hasClass("govuk-tag--green")) mustBe List(true, true)
    }

    "show 2 of 2 files uploaded, keeping the heading and guidance" in new ViewSetup {
      doc.select("p[aria-live=polite] strong").text() mustBe "2 of 2 files uploaded"
      doc.heading mustBe Some(ExpectedContent.heading)
      doc.para(1) mustBe Some(ExpectedContent.para1)
      doc.unorderedList(1) mustBe ExpectedContent.bullets
    }

    "have no upload form, file input or upscan fields" in new ViewSetup {
      doc.select("input[type=file]").size mustBe 0
      doc.select("input[type=hidden][name=testField1]").size mustBe 0
      doc.select("form[enctype=multipart/form-data]").size mustBe 0
      view.body must not include testHref
    }

    "have a Continue button posting to the identity evidence continue action" in new ViewSetup {
      doc.select("form").asScala.toList.map(_.attr("action")) mustBe List(controllers.fileupload.routes.UploadAttachmentController.continue.url)
      doc.select("form button").asScala.toList.map(_.text) mustBe List(ExpectedContent.continue)
    }
  }

  "The Upload Identity Evidence Page with a file name containing HTML (I8)" must {
    val unsafeFileName = "<script>a&b.txt"
    lazy val view: Html = uploadIdentityEvidencePage(None, Some(ExpectedContent.testName), 2, Seq(readyFile("unsafe-ref", unsafeFileName), secondFile), None)
    implicit val doc: Document = Jsoup.parse(view.body)

    "render the name as text in the row and in the hidden Remove text" in new ViewSetup {
      renderedFiles(doc).map(f => (f.fileName, f.removeHiddenText)) mustBe List(
        (unsafeFileName, unsafeFileName), ("second-bank-statement.pdf", "second-bank-statement.pdf")
      )
      doc.select("main script").size mustBe 0
      view.body must not include "<script>a&b.txt"
    }
  }

  "The Upload Identity Evidence Page in Welsh with both files uploaded (I9)" must {
    lazy val view: Html = uploadIdentityEvidencePage(None, Some(ExpectedContent.testName), 2, Seq(firstFile, secondFile), None)(request, welshMessages, appConfig)
    implicit val doc: Document = Jsoup.parse(view.body)

    "have the Welsh tag, Remove link, item labels, count and Continue" in new ViewSetup {
      renderedFiles(doc).map(f => (f.tag, f.removeText, f.itemLabel)) mustBe List(
        ("Wedi’i uwchlwytho", "Tynnu", "Eitem gyntaf o dystiolaeth"),
        ("Wedi’i uwchlwytho", "Tynnu", "Ail eitem o dystiolaeth")
      )
      doc.select("p[aria-live=polite] strong").text() mustBe "2 o 2 ffeil wedi’u huwchlwytho"
      doc.select("form button").text mustBe "Yn eich blaen"
    }
  }

  "The Upload Identity Evidence Page with three Ready files (I10)" must {
    lazy val view: Html = uploadIdentityEvidencePage(None, Some(ExpectedContent.testName), 2, Seq(firstFile, secondFile, thirdFile), None)
    implicit val doc: Document = Jsoup.parse(view.body)

    "list three rows, give the third no item label and keep a Remove link for each" in new ViewSetup {
      renderedFiles(doc).map(f => (f.fileName, f.itemLabel, f.removeHref)) mustBe List(
        ("first-utility-bill.pdf", ExpectedContent.labelFirst, controllers.fileupload.routes.RemoveDocumentController.show("first-file-ref").url),
        ("second-bank-statement.pdf", ExpectedContent.labelSecond, controllers.fileupload.routes.RemoveDocumentController.show("second-file-ref").url),
        ("third-lease.pdf", "", controllers.fileupload.routes.RemoveDocumentController.show("third-file-ref").url)
      )
    }
  }

  "The Upload Identity Evidence Page with both files uploaded and no name (I12)" must {
    lazy val view: Html = uploadIdentityEvidencePage(None, None, 2, Seq(firstFile, secondFile), None)
    implicit val doc: Document = Jsoup.parse(view.body)

    "fall back to the generic heading" in new ViewSetup {
      doc.heading mustBe Some(ExpectedContent.fallbackHeading)
      doc.title mustBe ExpectedContent.fallbackTitle
    }
  }
}

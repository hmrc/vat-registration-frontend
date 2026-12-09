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
import featuretoggle.FeatureToggleSupport
import models.PersonalDetails
import models.api._
import models.error.MissingAnswerException
import models.external.upscan._
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.mockito.ArgumentMatchers.{any, eq => eqTo}
import org.mockito.Mockito.{reset, verifyNoInteractions, when}
import play.api.i18n.{Lang, Messages, MessagesApi}
import play.api.mvc.Request
import play.api.test.FakeRequest
import testHelpers.VatRegSpec
import uk.gov.hmrc.govukfrontend.views.viewmodels.accordion.Section
import uk.gov.hmrc.govukfrontend.views.viewmodels.content.{HtmlContent, Text}
import viewmodels.{AdditionalDocumentsSummaryBuilder, UploadSummaryRowBuilder}

import java.time.LocalDateTime
import scala.concurrent.Future

class AdditionalDocumentsSummaryServiceSpec extends VatRegSpec with FeatureToggleSupport {

  implicit val fakeRequest: Request[_] = FakeRequest()
  implicit val appConfig: FrontendAppConfig = app.injector.instanceOf[FrontendAppConfig]
  implicit val messages: Messages = app.injector.instanceOf[MessagesApi].preferred(Seq(Lang("en")))

  val mockUpscanService: UpscanService = mock[UpscanService]

  val service = new AdditionalDocumentsSummaryService(
    mockAttachmentsService,
    mockUpscanService,
    new UploadSummaryRowBuilder,
    app.injector.instanceOf[AdditionalDocumentsSummaryBuilder]
  )

  val applicantFirstName = "Alice"
  val applicantLastName = "Applicant"
  val transactorFirstName = "Tom"
  val transactorLastName = "Transactor"

  def personalDetails(first: String, last: String): PersonalDetails =
    PersonalDetails(first, last, nino = None, identifiersMatch = true)

  def scheme(method: Option[AttachmentMethod]): VatScheme =
    validVatScheme.copy(
      attachments = method.map(m => Attachments(method = Some(m))),
      applicantDetails = Some(validFullApplicantDetailsPartnership.copy(personalDetails = Some(personalDetails(applicantFirstName, applicantLastName)))),
      transactorDetails = Some(validTransactorDetails.copy(personalDetails = Some(personalDetails(transactorFirstName, transactorLastName))))
    )

  def ready(attachmentType: AttachmentType, reference: String, fileName: String): UpscanDetails =
    UpscanDetails(
      attachmentType = attachmentType,
      reference = reference,
      fileStatus = Ready,
      uploadDetails = Some(UploadDetails(fileName, "application/pdf", LocalDateTime.of(2026, 1, 1, 0, 0), "checksum", 1))
    )

  def stubRequired(required: List[AttachmentType]): Unit =
    when(mockAttachmentsService.getAttachmentList(eqTo(testRegId))(any(), any()))
      .thenReturn(Future.successful(required))

  def stubUpscan(details: Seq[UpscanDetails]): Unit =
    when(mockUpscanService.fetchAllUpscanDetails(eqTo(testRegId))(any(), any()))
      .thenReturn(Future.successful(details))

  def contentOf(section: Option[Section]): Document = section match {
    case Some(Section(_, _, HtmlContent(html), _)) => Jsoup.parse(html.body)
    case other => fail(s"expected a section with html content but got $other")
  }

  override def beforeEach(): Unit = {
    super.beforeEach()
    reset(mockAttachmentsService)
    reset(mockUpscanService)
  }

  override def afterEach(): Unit = {
    disable(VrsNewAttachmentJourney)
    super.afterEach()
  }

  "getSection" must {

    "return None and make no calls when the switch is off (A1)" in {
      disable(VrsNewAttachmentJourney)

      await(service.getSection(scheme(Some(Upload)))) mustBe None

      verifyNoInteractions(mockAttachmentsService)
      verifyNoInteractions(mockUpscanService)
    }

    "return None and not call upscan when nothing is required (A2)" in {
      enable(VrsNewAttachmentJourney)
      stubRequired(Nil)

      await(service.getSection(scheme(Some(Upload)))) mustBe None

      verifyNoInteractions(mockUpscanService)
    }

    "return the method row only for Post and not call upscan (A3)" in {
      enable(VrsNewAttachmentJourney)
      stubRequired(List(VAT2))

      val section = await(service.getSection(scheme(Some(Post))))

      section.map(_.headingContent) mustBe Some(Text("Additional documents"))
      val doc = contentOf(section)
      doc.select(".govuk-summary-list__row").size mustBe 1
      doc.select(".govuk-summary-list__value").text mustBe "Post"
      doc.select("h3").size mustBe 0
      verifyNoInteractions(mockUpscanService)
    }

    "label identity documents with the applicant and the transactor names respectively (A5)" in {
      enable(VrsNewAttachmentJourney)
      stubRequired(List(IdentityEvidence, TransactorIdentityEvidence))
      stubUpscan(Seq(
        ready(PrimaryIdentityEvidence, "ref-a1", "applicant-primary.pdf"),
        ready(ExtraIdentityEvidence, "ref-a2", "applicant-extra.pdf"),
        ready(PrimaryTransactorIdentityEvidence, "ref-t1", "transactor-primary.pdf"),
        ready(ExtraTransactorIdentityEvidence, "ref-t2", "transactor-extra.pdf")
      ))

      val doc = contentOf(await(service.getSection(scheme(Some(Upload)))))

      def keyFor(token: String): String =
        doc.select("a[href$=\"" + hrefSuffixFor(token) + "\"]").first().closest(".govuk-summary-list__row").select(".govuk-summary-list__key").text

      def hrefSuffixFor(token: String): String =
        if (token.startsWith("extra")) s"/upload/$token?source=check-your-answers" else s"?source=check-your-answers#upload-row-$token"

      keyFor("primaryIdentityEvidence") mustBe "Proof of identity for Alice Applicant"
      keyFor("extraIdentityEvidence") mustBe "Identity evidence for Alice Applicant"
      keyFor("primaryTransactorIdentityEvidence") mustBe "Proof of identity for Tom Transactor"
      keyFor("extraTransactorIdentityEvidence") mustBe "Identity evidence for Tom Transactor"
    }

    "fail with MissingAnswerException when a required identity name is missing (A8)" in {
      enable(VrsNewAttachmentJourney)
      stubRequired(List(IdentityEvidence))
      stubUpscan(Nil)
      val noApplicantName = scheme(Some(Upload)).copy(applicantDetails = Some(validFullApplicantDetailsPartnership.copy(personalDetails = None)))

      intercept[MissingAnswerException](await(service.getSection(noApplicantName)))
    }

    "render only the method row when no required type has a row (A9)" in {
      enable(VrsNewAttachmentJourney)
      stubRequired(List(Attachment1614a))
      stubUpscan(Nil)

      val doc = contentOf(await(service.getSection(scheme(Some(Upload)))))

      doc.select(".govuk-summary-list__row").size mustBe 1
      doc.select(".govuk-summary-list__value").text mustBe "Upload"
      doc.select("h3").size mustBe 0
    }

    "return None when the method is unset (A10)" in {
      enable(VrsNewAttachmentJourney)
      stubRequired(List(VAT2))

      await(service.getSection(scheme(None))) mustBe None

      verifyNoInteractions(mockUpscanService)
    }

    "propagate a failure fetching upscan details (A13)" in {
      enable(VrsNewAttachmentJourney)
      stubRequired(List(VAT2))
      when(mockUpscanService.fetchAllUpscanDetails(eqTo(testRegId))(any(), any()))
        .thenReturn(Future.failed(new uk.gov.hmrc.http.InternalServerException("upscan down")))

      intercept[uk.gov.hmrc.http.InternalServerException](await(service.getSection(scheme(Some(Upload)))))
    }
  }
}

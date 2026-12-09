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

import controllers.attachments.{routes => attachmentRoutes}
import controllers.fileupload.{CheckYourAnswersReturn, routes => fileUploadRoutes}
import models.api.{AttachmentMethod, AttachmentType, Post, Upload}
import models.view.SummaryListRowUtils.optSummaryListRowString
import play.api.i18n.Messages
import play.twirl.api.HtmlFormat
import uk.gov.hmrc.govukfrontend.views.Aliases.{ActionItem, Actions, Key, Value}
import uk.gov.hmrc.govukfrontend.views.html.components.GovukSummaryList
import uk.gov.hmrc.govukfrontend.views.viewmodels.content.{HtmlContent, Text}
import uk.gov.hmrc.govukfrontend.views.viewmodels.summarylist.{SummaryList, SummaryListRow}

import javax.inject.{Inject, Singleton}

@Singleton
class AdditionalDocumentsSummaryBuilder @Inject()(govukSummaryList: GovukSummaryList,
                                                  h3: views.html.components.h3) {

  import AdditionalDocumentsSummaryBuilder._

  def build(method: AttachmentMethod, uploadRows: Seq[UploadSummaryRow])(implicit messages: Messages): HtmlFormat.Appendable = {
    val (methodAnswerKey, methodUrl, documentRows) = method match {
      case Upload => (MethodUploadKey, s"${attachmentRoutes.PostDocumentsChangeController.show.url}$QueryPrefix${CheckYourAnswersReturn.query}", uploadRows)
      case Post => (MethodPostKey, attachmentRoutes.AttachmentMethodController.show.url, Seq.empty[UploadSummaryRow])
    }

    val methodList: SummaryList = SummaryList(
      rows = optSummaryListRowString(MethodKey, Some(methodAnswerKey), Some(methodUrl)).toSeq
    )

    val documentSection: Seq[HtmlFormat.Appendable] =
      if (documentRows.isEmpty) Seq.empty
      else Seq(h3(UploadedDocumentsKey), govukSummaryList(SummaryList(rows = documentRows.map(documentRow))))

    HtmlFormat.fill((govukSummaryList(methodList) +: documentSection).toList)
  }

  private def changeHref(row: UploadSummaryRow): String =
    AttachmentType.map.get(row.attachmentType).filter(_ => UploadSummaryRowBuilder.ExtraIdentityTypes.contains(row.attachmentType)) match {
      case Some(token) => s"${fileUploadRoutes.UploadAttachmentController.show(token).url}$QueryPrefix${CheckYourAnswersReturn.query}"
      case None => s"${fileUploadRoutes.UploadSummaryController.show.url}$QueryPrefix${CheckYourAnswersReturn.query}$FragmentPrefix${row.id}"
    }

  private def documentRow(row: UploadSummaryRow)(implicit messages: Messages): SummaryListRow =
    SummaryListRow(
      key = Key(Text(row.label), DocumentKeyClasses),
      value = Value(HtmlContent(row.fileNames.map(fileName => fileNameMarkup(HtmlFormat.escape(fileName).body)).mkString)),
      actions = Some(Actions(items = Seq(
        ActionItem(
          href = changeHref(row),
          content = Text(messages("app.common.change")),
          visuallyHiddenText = Some(row.label)
        )
      )))
    )
}

object AdditionalDocumentsSummaryBuilder {
  val MethodKey = "cya.additionalDocuments.method"
  val MethodUploadKey = "cya.additionalDocuments.method.upload"
  val MethodPostKey = "cya.additionalDocuments.method.post"
  val UploadedDocumentsKey = "cya.additionalDocuments.uploadedDocuments"
  val FragmentPrefix = "#"
  val DocumentKeyClasses = "govuk-!-width-one-third"
  val QueryPrefix = "?"

  private def fileNameMarkup(escapedName: String): String = s"""<p class="govuk-body">$escapedName</p>"""
}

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

import forms.PostDocumentsChangeForm
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import play.api.data.Form
import play.api.mvc.Call
import views.VatRegViewSpec
import views.html.attachments.PostDocumentsChange

import scala.jdk.CollectionConverters._

class PostDocumentsChangeViewSpec extends VatRegViewSpec {

  lazy val view: PostDocumentsChange = app.injector.instanceOf[PostDocumentsChange]

  val errorForm: Form[Boolean] = PostDocumentsChangeForm().bind(Map.empty[String, String])
  val plainAction: Call = controllers.attachments.routes.PostDocumentsChangeController.submit
  val queryAction: Call = Call("POST", s"${plainAction.url}?source=check-your-answers")

  object English {
    val heading = "Posting your documents"
    val title = "Change to posting your documents"
    val para1 = "You have already uploaded all the documents we need for your VAT registration application."
    val para2 = "Choosing to post your documents now will delete all the documents you’ve uploaded."
    val question = "Do you still want to change to posting your documents?"
    val yes = "Yes"
    val no = "No, I want to stay with uploading"
    val error = "Select yes if you still want to change to posting your documents"
  }

  object Welsh {
    val heading = "Anfon eich dogfennau drwy’r post"
    val title = "Newid i anfon eich dogfennau drwy’r post"
    val para1 = "Rydych eisoes wedi uwchlwytho’r holl ddogfennau sydd eu hangen arnom ar gyfer eich cais i gofrestru ar gyfer TAW."
    val para2 = "Bydd dewis anfon eich dogfennau drwy’r post nawr yn dileu’r holl ddogfennau rydych wedi’u huwchlwytho."
    val question = "A ydych am newid i anfon eich dogfennau drwy’r post o hyd?"
    val yes = "Iawn"
    val no = "Na, rwyf am aros gyda uwchlwytho"
    val error = "Dewiswch ‘Iawn’ os ydych am newid i anfon eich dogfennau drwy’r post o hyd"
  }

  "The post documents change page" must {
    implicit val doc: Document = Jsoup.parse(view(PostDocumentsChangeForm(), true, plainAction).body)

    "have the correct title and heading (B1)" in new ViewSetup {
      doc.title mustBe s"${English.title} - Register for VAT - GOV.UK"
      doc.heading mustBe Some(English.heading)
    }

    "have both paragraphs when all documents are uploaded (W21)" in new ViewSetup {
      doc.paras must contain allOf(English.para1, English.para2)
    }

    "have only the second paragraph when documents are incomplete (W21)" in {
      val incompleteDoc = Jsoup.parse(view(PostDocumentsChangeForm(), false, plainAction).body)

      incompleteDoc.select("main p").eachText().asScala.toList must contain(English.para2)
      incompleteDoc.select("main p").eachText().asScala.toList must not contain English.para1
    }

    "use the question as the legend of the radios (B1)" in new ViewSetup {
      doc.select("fieldset legend").text mustBe English.question
    }

    "have unchecked Yes and No radios (B1)" in new ViewSetup {
      doc.select("input[value=true]").hasAttr("checked") mustBe false
      doc.select("input[value=false]").hasAttr("checked") mustBe false
      doc.select("label[for=value]").text mustBe English.yes
      doc.select("label[for=value-no]").text mustBe English.no
    }

    "have a continue button and post to the submit route (B1)" in new ViewSetup {
      doc.select("button[type=submit]").text mustBe "Continue"
      doc.select("form").attr("action") mustBe plainAction.url
    }

    "use the form action it is given (W21)" in {
      val queryDoc = Jsoup.parse(view(PostDocumentsChangeForm(), true, queryAction).body)

      queryDoc.select("form").attr("action") mustBe "/register-for-vat/post-documents-change?source=check-your-answers"
    }

    "show the error summary, inline error and error title when no answer is given (B8)" in {
      val errorDoc = Jsoup.parse(view(errorForm, true, plainAction).body)

      errorDoc.title mustBe s"Error: ${English.title} - Register for VAT - GOV.UK"
      errorDoc.select(".govuk-error-summary__list a[href=#value]").text mustBe English.error
      errorDoc.select("#value-error").text mustBe s"Error: ${English.error}"
    }

    "render the Welsh content (B17)" in {
      val welshDoc = Jsoup.parse(view(PostDocumentsChangeForm(), true, plainAction)(request, welshMessages, appConfig).body)

      welshDoc.select("h1").text mustBe Welsh.heading
      welshDoc.title must include(Welsh.title)
      welshDoc.select("main p").eachText().asScala.toList must contain allOf(Welsh.para1, Welsh.para2)
      welshDoc.select("fieldset legend").text mustBe Welsh.question
      welshDoc.select("label[for=value]").text mustBe Welsh.yes
      welshDoc.select("label[for=value-no]").text mustBe Welsh.no
    }

    "render the Welsh content without the first paragraph when documents are incomplete (W21)" in {
      val welshDoc = Jsoup.parse(view(PostDocumentsChangeForm(), false, plainAction)(request, welshMessages, appConfig).body)

      val paras = welshDoc.select("main p").eachText().asScala.toList
      paras must contain(Welsh.para2)
      paras must not contain Welsh.para1
    }

    "render the Welsh error (B18)" in {
      val welshDoc = Jsoup.parse(view(errorForm, true, plainAction)(request, welshMessages, appConfig).body)

      welshDoc.select(".govuk-error-summary__list a[href=#value]").text mustBe Welsh.error
    }
  }
}

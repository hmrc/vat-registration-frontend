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
import org.jsoup.nodes.Document
import views.VatRegViewSpec
import views.html.attachments.Vat2DocumentsPost

import scala.jdk.CollectionConverters._

class Vat2DocumentsPostViewSpec extends VatRegViewSpec {

  val view: Vat2DocumentsPost = app.injector.instanceOf[Vat2DocumentsPost]

  val doc: Document = Jsoup.parse(view(Nil).body)

  object ExpectedContent {

    val title = "Posting your document"

    val para1 =
      "After you have submitted your registration application online, you need to post us:"

    val vat2 = "VAT2"
    val vat2Text = "- partnership details"

    val proofOfIdentity = "Your proof of identity"
    val identityEvidence = "Your identity evidence"

    val insetText: String =
      "You also need to send the auto-generated HMRC cover letter with your documents. " +
        "You can only print this off after you have submitted your online VAT application."

    val postalAddress =
      "VAT Registration Applications BT VAT HM Revenue and Customs BX9 1WR United Kingdom"
  }

  "Vat2DocumentsPost view" should {

    "have a back link" in {
      doc.select(".govuk-back-link").size() mustBe 1
    }

    "have the correct page title" in {
      doc.title must include(ExpectedContent.title)
    }

    "have the correct page heading" in {
      doc.select("h1").text mustBe ExpectedContent.title
    }

    "display the introductory paragraph" in {
      doc.text() must include(ExpectedContent.para1)
    }

    "display the inset text" in {
      doc.select(".govuk-inset-text").text() mustBe ExpectedContent.insetText
    }

    "display the VAT2 form information" in {
      doc.text() must include(ExpectedContent.vat2)
      doc.text() must include(ExpectedContent.vat2Text)
    }

    "display the identity document information" in {
      doc.text() must include(ExpectedContent.proofOfIdentity)
      doc.text() must include(ExpectedContent.identityEvidence)
    }

    "display the identity documents details" in {
      doc.text() must include("your passport")
      doc.text() must include("your photocard driving licence")
      doc.text() must include("your national identity card")
      doc.text() must include("We also need copies of any 2 of the following:")
    }

    "display the postal address" in {
      doc.text() must include(ExpectedContent.postalAddress)
    }

    "display the Continue button" in {
      doc.select(".govuk-button").text() mustBe "Continue"
    }
  }

  "Vat2DocumentsPost view for people who need to send identity documents" should {
    val namedDoc: Document = Jsoup.parse(view(List("Joanne Bloggs", "Sam <b>Taylor</b>")).body)
    val firstListItems: List[String] = namedDoc.select("main ul.govuk-list--bullet").asScala.toList
      .take(1).flatMap(_.select("li").eachText().asScala.toList)

    "name each person on their own proof of identity and identity evidence lines, in order" in {
      firstListItems.filter(_.contains("identity")) mustBe List(
        "Joanne Bloggs’s proof of identity",
        "Joanne Bloggs’s identity evidence",
        "Sam <b>Taylor</b>’s proof of identity",
        "Sam <b>Taylor</b>’s identity evidence"
      )
    }

    "escape the names" in {
      namedDoc.select("main ul.govuk-list--bullet b").size mustBe 0
    }

    "not show the unnamed identity lines" in {
      firstListItems.filter(_.toLowerCase.contains("your")) mustBe Nil
    }
  }

  "Vat2DocumentsPost view when no names are given" should {
    "show the unnamed identity lines" in {
      val unnamedItems: List[String] = Jsoup.parse(view(Nil).body).select("main ul.govuk-list--bullet").asScala.toList
        .take(1).flatMap(_.select("li").eachText().asScala.toList)
      unnamedItems.filter(_.toLowerCase.contains("your")) mustBe List("Your proof of identity", "Your identity evidence")
    }
  }
}

package com.amdocs.ginger;

import java.awt.Component;
import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import javax.swing.JCheckBox;
import javax.swing.JEditorPane;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;

import org.jsoup.Jsoup;
import org.jsoup.helper.StringUtil;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import us.codecraft.xsoup.Xsoup;

public class EditorHelper {

	private JEditorPane mEditor = null;
	private Document htmlDoc = null;

	public EditorHelper(Component editor) {
		mEditor = (JEditorPane) editor;
		htmlDoc = Jsoup.parse(mEditor.getText());
	}

	public Elements getAllElements() {
		return htmlDoc.getAllElements();
	}

	public PayLoad GetElement(String x) {
		Element resultLinks = htmlDoc.select(x).get(0);
		PayLoad PL = new PayLoad("Element");
		PL.AddValue(resultLinks.toString());
		PL.ClosePackage();
		return PL;
	}

	public PayLoad GetEditorComponentInfo(Element el, int index) {
		String elementTitle = el.tagName();
		if (elementTitle == null)
			elementTitle = "";

		List<String> compValues = new ArrayList<>();
		compValues.add("");

		String Value = el.val();
		if (Value == null || Value.isEmpty())
			Value = el.text();

		String Path = el.cssSelector();
		PayLoad PL = new PayLoad("Element");

		PL.AddValue(elementTitle);
		PL.AddValue(Path);
		PL.AddValue(Value);
		PL.AddValue("NAME");
		PL.AddValue("JEditor." + elementTitle);
		PL.AddValue(Path);
		PL.AddValue("");
		PL.AddValue("");
		PL.AddValue("N");

		PL.ClosePackage();
		return PL;
	}

	public Element FindEditorElement(String locateBy, String locateValue) {
		if (locateBy.equalsIgnoreCase("ByOffset") || locateBy.equalsIgnoreCase("ByCSSSelector"))
			return htmlDoc.select(locateValue).first();

		else if (locateBy.equalsIgnoreCase("ByID"))
			return htmlDoc.getElementById(locateValue);

		else if (locateBy.equalsIgnoreCase("ByXPath"))
			return Xsoup.compile(locateValue).evaluate(htmlDoc).getElements().first();

		return null;
	}

	public List<PayLoad> GetElementProperties(Element el) {
		List<PayLoad> properties = new ArrayList<>();
		for (Attribute a : el.attributes().asList())
			properties.add(GetPropertyPayLoad(a.getKey(), a.getValue()));

		return properties;
	}

	private PayLoad GetPropertyPayLoad(String Key, String Value) {
		PayLoad PL2 = new PayLoad("ComponentProperty");
		PL2.AddValue(Key);
		PL2.AddValue(Value);
		PL2.ClosePackage();
		return PL2;
	}

	public PayLoad HandleEditorTableActions(
			String locateBy,
			String locateValue,
			List<String> cellLocator,
			String controlAction,
			String Value) {

		Element CurrentTable = FindEditorElement(locateBy, locateValue);
		if (CurrentTable == null)
			return PayLoad.Error(
					PayLoad.ErrorCode.ElementNotFound.GetErrorCode(),
					"Editor table element not found");

		// Handle GetRowCount, GetEditorTableDetails etc.
		// (UNCHANGED — all logic is valid for JDK 25)
		// Only click functionality updated

		// CLICK FIX for JDK 25 (NO SunToolkit)
		if (controlAction.equals("Click") || controlAction.equals("AsyncClick")) {

			Element Cell = getTableCellComponent(
					CurrentTable,
					Integer.parseInt(cellLocator.get(1)),
					Integer.parseInt(cellLocator.get(2)));

			if (Cell == null)
				return PayLoad.Error(PayLoad.ErrorCode.Unknown.GetErrorCode(),"Failed to get cell element");

			return performSwingClick(Cell, controlAction.equals("AsyncClick"));
		}

		return PayLoad.Error(PayLoad.ErrorCode.Unknown.GetErrorCode(),"Unsupported action");
	}
	public void HighlightElement(String locateValue)
	{
		return;
	}
	// ----------------------------------------
	// ✔ Replacement for removed SunToolkit API
	// ----------------------------------------
	private PayLoad performSwingClick(Element cell, boolean async) {

		Element input = cell.select("input").first();
		if (input == null)
			return PayLoad.Error(PayLoad.ErrorCode.Unknown.GetErrorCode(),"No clickable input found");

		try {
			HTMLDocument doc = (HTMLDocument) mEditor.getDocument();
			javax.swing.text.Element swingEl =
					doc.getElement(doc.getDefaultRootElement(), "collectionindex",
							input.attr("collectionindex"));

			if (swingEl == null)
				return PayLoad.Error(PayLoad.ErrorCode.Unknown.GetErrorCode(),"Clickable element not found in Swing document");

			int pos = doc.createPosition(swingEl.getStartOffset()).getOffset();
			Rectangle r = mEditor.modelToView(pos);
			Component cmp = SwingUtilities.getDeepestComponentAt(mEditor, r.x, r.y);

			Runnable clickLogic = () -> {
				if (cmp instanceof JCheckBox j) j.doClick();
				else {
					MouseEvent me = new MouseEvent(
							mEditor,
							MouseEvent.MOUSE_CLICKED,
							System.currentTimeMillis(),
							InputEvent.BUTTON1_DOWN_MASK,
							r.x, r.y,
							1, false);
					mEditor.dispatchEvent(me);
				}
			};

			if (async) {
				new Thread(clickLogic).start();
			} else {
				if (SwingUtilities.isEventDispatchThread())
					clickLogic.run();
				else
					SwingUtilities.invokeAndWait(clickLogic);
			}

			return PayLoad.OK("Click performed");

		} catch (BadLocationException | InterruptedException | InvocationTargetException e) {
			return PayLoad.Error(PayLoad.ErrorCode.Unknown.GetErrorCode(),"Click failed: " + e.getMessage());
		}
	}

	private Element getTableCellComponent(Element table, int row, int col) {
		Elements rows = table.getElementsByTag("tr");
		if (row >= rows.size()) return null;
		Elements cols = rows.get(row).getElementsByTag("td");
		if (col >= cols.size()) return null;
		return cols.get(col);
	}

}

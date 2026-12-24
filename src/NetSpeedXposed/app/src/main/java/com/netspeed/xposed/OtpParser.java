package com.netspeed.xposed;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds a one-time code in an SMS. Pure text work: no storage, no network, no logs. Returns null when unsure. */
final class OtpParser {
  private static final Pattern KEY = Pattern.compile("(?i)\\b(otp|o\\.t\\.p|one[- ]?time[- ]?(?:password|pass ?code|pin|code)|verification (?:code|pin)|(?:security|login|log-in|auth(?:entication|orisation|orization)?|access|confirmation|secret|activation|delivery|start|pickup|account|ride|trip) (?:code|pin|key)|passcode|verify|code)\\b|ओटीपी|सत्यापन|पासवर्ड|कोड|संकेतांक|<#>");
  private static final Pattern CAND = Pattern.compile("(?<![A-Za-z0-9])(?:[A-Z]{1,2}-(\\d{4,8})|(\\d{3}[ -]\\d{3})|(\\d{4,8})|((?=[A-Z0-9]*\\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{6,8}))(?![A-Za-z0-9])");
  private static final Pattern BEFORE_BAD = Pattern.compile("(?i)(?:rs\\.?|inr|₹|a/c(?: no\\.?)?|acct?\\.?|account(?: no\\.?| number)?|card(?: no\\.?| number)?|ending(?: with| in)?|ref(?:erence)?(?: no\\.?| id)?|txn(?: id)?|utr|order(?: id| no\\.?)?|id|awb|call|helpline|sms|tel|ph|to|x+|\\*+|vehicle|flight|pnr)\\s*[:#.-]?\\s*(?:x+|\\*+)?$");
  private static final Pattern AFTER_BAD = Pattern.compile("(?i)^\\s*(?:/-|\\.\\d{2}\\b|,\\d|%|(?:rs|inr|rupees|mins?|minutes|secs?|seconds|hrs?|hours|days?|mb|gb)\\b|[/-]\\d{1,2}[/-])");
  private static final Pattern NEAR_AFTER = Pattern.compile("(?i)^[\\s.,:;\"'*-]*(?:is|as|to be|जो|हे|है|आहे)?[\\s.,:;\"'*-]*(?:your|the|an?|आपका|तुमचा)?\\s*(?:[\\w&.@/-]+\\s+){0,5}?(?:otp|one[- ]?time|verification|code|passcode|pin|login|ओटीपी|कोड)");
  private static final Pattern NEAR_BEFORE = Pattern.compile("(?i)(?:otp|password|code|pin|passcode|key|ओटीपी|कोड|पासवर्ड)\\W{0,4}(?:\\([^)]{0,20}\\))?\\s*(?:(?:for|to|of|from|on|at|with)\\s+[^\\d]{1,90}?)?\\s*(?:is|as|आहे|है|:|-|=|–)?\\W{0,6}$");
  private static final Pattern STRONG = Pattern.compile("(?i)\\botp\\b|one[- ]?time[- ]?(?:pass|pin)|verification code|ओटीपी");
  private static final Pattern PROMO = Pattern.compile("(?i)% ?off|\\bflat\\b.*\\boff\\b|discount|cashback|coupon|promo|\\bsale\\b|t&c");
  private static final Pattern ENTER = Pattern.compile("(?i)\\b(?:enter|use|type|submit)\\W*$");
  private static final Pattern TO_VERIFY = Pattern.compile("(?i)^\\W*(?:to|for)\\s+(?:verify|confirm|log ?in|sign ?in|authenticate|register|complete|activate|continue|reset)");
  private static final Pattern USE_TO = Pattern.compile("(?i)\\b(?:enter|use)\\s+\\d{4,8}\\s+(?:to|for)\\s+(?:verify|confirm|log ?in|sign ?in|authenticate|register|activate)");
  private static final Pattern MONEY = Pattern.compile("(?i)(?:rs\\.?|inr|₹)\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)");
  private static final Pattern PAY = Pattern.compile("(?i)\\b(?:txn|transaction|payment|pay|purchase|spend|transfer|imps|neft|merchant|loan)\\b|\\bfor\\s+(?:rs\\.?|inr|₹)|₹");
  private static final Pattern NOT_PAY = Pattern.compile("(?i)cashback|discount|reward|\\boff\\b");

  /** The amount being paid, such as "1,250.00", or null when the SMS is not clearly about one payment. */
  static String amount(String s) {
    if (s == null || !PAY.matcher(s).find() || NOT_PAY.matcher(s).find()) return null;
    Matcher m = MONEY.matcher(s); String one = null;
    while (m.find()) { if (one != null) return null; one = m.group(1).replaceAll(",$", ""); }
    return one;
  }

  static String find(String s) {
    if (s == null) return null; s = s.replace('\u00a0',' ').replaceAll("[\\u200b-\\u200f\\u2066-\\u2069]","");
    if (!KEY.matcher(s).find() && !USE_TO.matcher(s).find()) return null;
    String scan = s.replaceAll("(?i)https?://\\S+|www\\.\\S+|\\b[\\w-]+\\.(?:com|in|co|ly|me|app)/\\S+", " ");
    String best=null; int top=0, pos=0; Matcher m=CAND.matcher(scan);
    while (m.find()) {
      boolean mixed = m.group(4)!=null; String v = m.group(1)!=null?m.group(1):m.group(2)!=null?m.group(2).replaceAll("[ -]",""):m.group(3)!=null?m.group(3):m.group(4);
      String b=scan.substring(Math.max(0,m.start()-130),m.start()), a=scan.substring(m.end(),Math.min(scan.length(),m.end()+90)); int sc=0;
      boolean nb=NEAR_BEFORE.matcher(b).find(), na=NEAR_AFTER.matcher(a).find();
      if (!nb && STRONG.matcher(b).find() && b.matches("(?is).*(?:\\bis|:)\\s*$")) nb=true;
      if (PROMO.matcher(s).find() && !STRONG.matcher(s).find()) sc-=12;
      if (ENTER.matcher(b).find() && TO_VERIFY.matcher(a).find()) na=true;
      if (nb) sc+=6; if (na) sc+=6; if (v.length()==6) sc+=2; else if (v.length()==4) sc+=1;
      if (BEFORE_BAD.matcher(b).find() && !(nb && b.matches("(?is).*\\b(?:otp|code|pin|password)\\W*(?:is|:)?\\W*$"))) sc-=8;
      if (AFTER_BAD.matcher(a).find()) sc-=8;
      if (v.matches("(?:19|20)\\d\\d") && !nb && !na) sc-=6;
      if (mixed && !nb && !na) sc-=8;
      if (scan.substring(0,m.start()).trim().isEmpty() || scan.substring(0,m.start()).trim().equals("<#>")) sc+=2;
      if (sc>top) { top=sc; best=v; }
    }
    return top>=6 ? best : null;
  }
}

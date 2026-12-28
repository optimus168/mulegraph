#!/usr/bin/env bash
# MuleHunter Shield emulator demo from WSL or Linux/macOS: same stories as send_demo_sms.ps1 (see there for details).
# Usage: ./demo/send_demo_sms.sh mistake|later|job|fake|takeover|normal [delay-seconds]
set -euo pipefail
story=${1:?usage: send_demo_sms.sh mistake|later|job|fake|takeover|normal [delay]}
delay=${2:-6}
ADB=${ADB:-adb}
command -v "$ADB" >/dev/null 2>&1 || ADB=/mnt/c/Users/$(cmd.exe /c 'echo %USERNAME%' 2>/dev/null | tr -d '\r')/AppData/Local/Android/Sdk/platform-tools/adb.exe
d=$(date +%d-%m-%y); bank=56161
sms() { "$ADB" emu sms send "$1" "$2" >/dev/null; printf 'SMS  %-14s %s\n' "$1" "$2"; sleep "$delay"; }
geo() { "$ADB" emu geo fix "$2" "$1" >/dev/null; echo "GPS  phone is now near $3"; }   # adb wants longitude first
case "$story" in
  mistake)
    sms $bank "Rs.45,000.00 credited to A/c XX4821 on $d by UPI ref 634512345678 from VPA rahul.k7731@okaxis. Avl Bal Rs.52,310.00 -HDFC Bank"
    sms +919812345670 "Hello ji, I sent Rs 45000 to your account by mistake, it was for my brother's hospital. Please return it urgently to refund.help77@ybl, my bank app is not working."
    sms $bank "Rs.45,000.00 debited from A/c XX4821 on $d to VPA refund.help77@ybl UPI Ref 634598765432. Not you? Call the number on your card -HDFC Bank" ;;
  later)   # after "mistake" and after saving a plan that stops refund.help77@ybl: don't clear history in between
    sms +919812345670 "Hello ji, you returned only part of the money I sent by mistake, please return Rs 5000 more to refund.help77@ybl today."
    sms $bank "Rs.5,000.00 debited from A/c XX4821 on $d to VPA refund.help77@ybl UPI Ref 634598760001. Not you? Call the number on your card -HDFC Bank" ;;
  job)
    sms +918899001122 "Part time job! Earn Rs 3,000 daily from home. Just receive payments in your account and forward to our agent, keep 5% commission. Reply YES to start."
    sms $bank "Rs.9,800.00 credited to A/c XX4821 on $d by UPI ref 634500001111 from VPA priya.s4410@oksbi. Avl Bal Rs.17,110.00 -HDFC Bank"
    sms $bank "Rs.12,500.00 credited to A/c XX4821 on $d by UPI ref 634500002222 from VPA quickloan.desk@ybl. Avl Bal Rs.29,610.00 -HDFC Bank"
    sms $bank "Rs.14,200.00 credited to A/c XX4821 on $d by UPI ref 634500003333 from VPA m.verma1988@okicici. Avl Bal Rs.43,810.00 -HDFC Bank"
    sms $bank "Rs.34,900.00 debited from A/c XX4821 on $d to VPA collect.agent09@ybl UPI Ref 634500004444. Not you? Call the number on your card -HDFC Bank" ;;
  fake)
    sms +917012345678 "Dear Customer, Rs.25,000.00 credited to your A/c XX9902 by IMPS ref 623456789012. Avl bal Rs.31,200.00 - Bank"
    sms +917012345678 "Sir I transferred 25000 by mistake to you, kindly send back to my GPay 7012345678, very urgent please" ;;
  takeover)
    geo 19.0760 72.8777 Mumbai
    sms $bank "Your HDFC Bank NetBanking was logged in from a new device (Android) on $d. Not you? Call the number on your card. -HDFC Bank"
    sms $bank "Rs.20,000.00 withdrawn at ATM DELHI CONNAUGHT PLACE from A/c XX4821 on $d. Avl Bal Rs.32,310.00 -HDFC Bank" ;;
  normal)
    sms $bank "Rs.62,000.00 credited to A/c XX4821 on $d by NEFT from ACME SOFTWARE PVT LTD. Avl Bal Rs.68,400.00 -HDFC Bank"
    sms $bank "Rs.18,000.00 debited from A/c XX4821 on $d to VPA sharma.landlord@okaxis UPI Ref 634511112222 -HDFC Bank"
    sms $bank "Rs.1,240.00 spent on HDFC Bank Debit Card XX4821 at BIG BAZAAR PUNE on $d. Avl Bal Rs.49,160.00" ;;
  *) echo "unknown story: $story" >&2; exit 2 ;;
esac
echo "Done. Open MuleHunter Shield (or tap the notification)."

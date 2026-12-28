<#
  MuleHunter Shield emulator demo: sends synthetic bank SMS to the running Android emulator, as if a bank and a scammer sent them.
  Every name, UPI ID and number is invented. The bank sender is 56161 (the app treats it as a bank: Settings > Demo > Bank sender numbers).

  Usage (from the project folder, emulator running, app installed and set up with SMS + location allowed):
    .\demo\send_demo_sms.ps1 mistake      # stranger's money arrives, "send it back" request, money goes out
    .\demo\send_demo_sms.ps1 later        # after "mistake" and a saved plan: asked for more, Rs 5,000 paid to a stop-list contact
    .\demo\send_demo_sms.ps1 job          # part-time job offer, 3 strangers pay in, most of it forwarded
    .\demo\send_demo_sms.ps1 fake         # fake "credited" SMS from a mobile number + refund request
    .\demo\send_demo_sms.ps1 takeover     # new-device login, then an ATM withdrawal in Delhi while the phone is in Mumbai
    .\demo\send_demo_sms.ps1 normal       # salary, rent, shopping: at most a low "worth knowing" note for the new employer
  Options: -Delay <seconds between messages, default 6>
  Between stories: Settings > Message history > Clear message history, so stories don't merge. Exception: "later" continues "mistake".
#>
param(
  [Parameter(Mandatory = $true)][ValidateSet('mistake', 'later', 'job', 'fake', 'takeover', 'normal')][string]$Story,
  [int]$Delay = 6
)
$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (-not (Test-Path $adb)) { $adb = 'adb' }
$d = Get-Date -Format 'dd-MM-yy'
$bank = '56161'

function Sms([string]$from, [string]$text) {
  & $adb emu sms send $from $text | Out-Null
  Write-Host ("SMS  {0,-14} {1}" -f $from, $text)
  Start-Sleep -Seconds $Delay
}
function Geo([double]$lat, [double]$lon, [string]$label) {
  & $adb emu geo fix $lon $lat | Out-Null   # note: longitude first
  Write-Host "GPS  phone is now near $label"
}

switch ($Story) {
  'mistake' {
    Sms $bank "Rs.45,000.00 credited to A/c XX4821 on $d by UPI ref 634512345678 from VPA rahul.k7731@okaxis. Avl Bal Rs.52,310.00 -HDFC Bank"
    Sms '+919812345670' "Hello ji, I sent Rs 45000 to your account by mistake, it was for my brother's hospital. Please return it urgently to refund.help77@ybl, my bank app is not working."
    Sms $bank "Rs.45,000.00 debited from A/c XX4821 on $d to VPA refund.help77@ybl UPI Ref 634598765432. Not you? Call the number on your card -HDFC Bank"
  }
  'later' {
    Sms '+919812345670' "Hello ji, you returned only part of the money I sent by mistake, please return Rs 5000 more to refund.help77@ybl today."
    Sms $bank "Rs.5,000.00 debited from A/c XX4821 on $d to VPA refund.help77@ybl UPI Ref 634598760001. Not you? Call the number on your card -HDFC Bank"
  }
  'job' {
    Sms '+918899001122' "Part time job! Earn Rs 3,000 daily from home. Just receive payments in your account and forward to our agent, keep 5% commission. Reply YES to start."
    Sms $bank "Rs.9,800.00 credited to A/c XX4821 on $d by UPI ref 634500001111 from VPA priya.s4410@oksbi. Avl Bal Rs.17,110.00 -HDFC Bank"
    Sms $bank "Rs.12,500.00 credited to A/c XX4821 on $d by UPI ref 634500002222 from VPA quickloan.desk@ybl. Avl Bal Rs.29,610.00 -HDFC Bank"
    Sms $bank "Rs.14,200.00 credited to A/c XX4821 on $d by UPI ref 634500003333 from VPA m.verma1988@okicici. Avl Bal Rs.43,810.00 -HDFC Bank"
    Sms $bank "Rs.34,900.00 debited from A/c XX4821 on $d to VPA collect.agent09@ybl UPI Ref 634500004444. Not you? Call the number on your card -HDFC Bank"
  }
  'fake' {
    Sms '+917012345678' "Dear Customer, Rs.25,000.00 credited to your A/c XX9902 by IMPS ref 623456789012. Avl bal Rs.31,200.00 - Bank"
    Sms '+917012345678' "Sir I transferred 25000 by mistake to you, kindly send back to my GPay 7012345678, very urgent please"
  }
  'takeover' {
    Geo 19.0760 72.8777 'Mumbai'
    Sms $bank "Your HDFC Bank NetBanking was logged in from a new device (Android) on $d. Not you? Call the number on your card. -HDFC Bank"
    Sms $bank "Rs.20,000.00 withdrawn at ATM DELHI CONNAUGHT PLACE from A/c XX4821 on $d. Avl Bal Rs.32,310.00 -HDFC Bank"
  }
  'normal' {
    Sms $bank "Rs.62,000.00 credited to A/c XX4821 on $d by NEFT from ACME SOFTWARE PVT LTD. Avl Bal Rs.68,400.00 -HDFC Bank"
    Sms $bank "Rs.18,000.00 debited from A/c XX4821 on $d to VPA sharma.landlord@okaxis UPI Ref 634511112222 -HDFC Bank"
    Sms $bank "Rs.1,240.00 spent on HDFC Bank Debit Card XX4821 at BIG BAZAAR PUNE on $d. Avl Bal Rs.49,160.00"
  }
}
Write-Host "Done. Open MuleHunter Shield (or tap the notification)."

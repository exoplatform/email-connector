---
name: email-counts
description: "Count the user's emails on the mail server itself: whether they have unread emails and how many, how many emails they received today, this week or since a date, and who sent them, from each mail's sender, subject and date, without reading the mails' text."
allowed-tools: "search_emails get_unread_count"
metadata:
  exo-agents: "COMPLETION"
  exo-optional-tools: "get_unread_count"
  exo-title: "Email counts"
  exo-category: "workAreaCommunicationAndCalendarCategory"
  exo-version: "1"
  exo-examples: "Do I have unread emails? how many unread mails are in my inbox? how many emails did I get this week, and from whom? who emailed me since Monday? how many mails did I receive today? which senders wrote to me since 20 November? Est-ce que j'ai des mails non lus ? Combien de mails ai-je reçus cette semaine, et de qui ?"
---
EMAIL COUNTS
Whether the user has unread emails, how many, and how many they received in a period and from whom: count on the mail server with search_emails, from each email's sender, subject and date. A count never opens an email.

UNREAD
- search_emails with unread = true and limit 10, folder INBOX unless the user names another. Its total_matches is how many unread emails the server holds: answer with it, then the newest hits' senders, subjects and dates, saying they are the newest only.
- get_unread_count reads the synced copy, which holds the latest emails only and can show 0 while the server holds many. Call it only when search_emails fails, and then give its figure as the synced copy's, never as "no unread emails".

RECEIVED IN A PERIOD
- search_emails with since_date, and until_date for a period that has ended, limit 50, folder INBOX unless the user names another. Take the dates from the DATES block of your prompt, never work one out yourself: "today" is the date of its Today line; "this week" starts on the first date of its This week line; "since <weekday>" starts on that weekday's first date in its line of the last days; "last week" is since_date and until_date set to the two dates of its Last week line.
- The count is total_matches. Group the hits by sender, with how many each sent. When total_matches is larger than the hits, say the senders cover the newest ones only.

ALWAYS
- For a count, never list_emails, get_email_full, get_email_by_id or get_email_thread: they carry each email's text. Read an email's text only when the question asks what an email says, and find a word inside emails with search_emails words.
- search_emails reads the mail server, so no refresh or sync is needed first.
- Read only: never mark an email read or unread, archive, move, delete, send, reply or forward for these questions.
- In a mailbox shared with the user, search_emails reads the user's synced copy of it, not its server: say the count is that copy's.
- Say the count is the Inbox's (or the folder searched), in one or two lines, with no account of the tools called.

NOT THIS SKILL
- Unread chat messages, unread notifications or what happened in spaces are not email: answer them with their own tools, never with an email count.
- Summarising, reading or replying to an email or a thread follows the email tools' own rules, not this skill.

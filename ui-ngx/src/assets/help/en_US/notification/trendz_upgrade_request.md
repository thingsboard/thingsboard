#### Trendz upgrade request notification templatization

<div class="divider"></div>
<br/>

Notification subject and message fields support templatization.
The list of available templatization parameters depends on the template type.
See the available types and parameters below:

Available template parameters:

* `addon` - 'Trendz Analytics';
* `userEmail` - email of the user who sends the request;
* `releaseNotesUrl` - link to the Trendz Analytics release notes;
* `requiredVersion` - minimum Trendz version the request asks for, for ex: '1.17.0';
* `recipientTitle` - title of the recipient (first and last name if specified, email otherwise);
* `recipientEmail` - email of the recipient;
* `recipientFirstName` - first name of the recipient;
* `recipientLastName` - last name of the recipient;

Parameter names must be wrapped using `${...}`. For example: `${userEmail}`.
You may also modify the value of the parameter with one of the suffixes:

* `upperCase`, for example - `${userEmail:upperCase}`
* `lowerCase`, for example - `${userEmail:lowerCase}`
* `capitalize`, for example - `${userEmail:capitalize}`

To localize the notification, use `translate` suffix: `${some.translation.key:translate}`

For example, if you have a custom translation key `custom.notifications.greetings` with value `Hello, ${recipientFirstName}!`, the template
`${custom.notifications.greetings:translate}` will be transformed to `Hello, John!`.
The needed locale is taken from recipient's profile settings, using English by default.

<div class="divider"></div>

##### Examples

Let's assume a tenant administrator asks to upgrade Trendz Analytics to version 1.17.0.
The following template:

```text
${userEmail} is requesting an upgrade of ${addon} to version ${requiredVersion} or newer.
{:copy-code}
```

will be transformed to:

```text
johndoe@company.com is requesting an upgrade of Trendz Analytics to version 1.17.0 or newer.
```

<br/>

<br>
<br>

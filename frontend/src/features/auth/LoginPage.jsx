import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useLocation } from 'react-router'
import { z } from 'zod'

import { Alert, Button, TextField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { applyServerErrors, emailField } from '../../lib/forms.js'
import { AuthLayout } from './AuthLayout.jsx'
import { useApplySignIn } from './session.js'

const schema = z.object({
  email: emailField,
  password: z.string().min(1, 'Enter your password.'),
})

export function LoginPage() {
  const location = useLocation()
  const applySignIn = useApplySignIn()
  const [formError, setFormError] = useState(null)
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({ resolver: zodResolver(schema), defaultValues: { email: '', password: '' } })

  async function onSubmit(values) {
    setFormError(null)
    try {
      // Signing in re-renders this page's guard, which then moves on to the page the person wanted.
      applySignIn(await api('/api/v1/auth/login', { method: 'POST', body: values }))
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  return (
    <AuthLayout
      title="Sign in"
      description="Welcome back."
      footer={
        <>
          New to InvoiceGuard?{' '}
          <Link to="/register" className="font-medium text-brand underline">
            Create an account
          </Link>
        </>
      }
    >
      <form onSubmit={handleSubmit(onSubmit)} noValidate className="space-y-5">
        {location.state?.notice && <Alert tone="success">{location.state.notice}</Alert>}
        {formError && <Alert tone="error">{formError}</Alert>}
        <TextField
          label="Email address"
          type="email"
          autoComplete="email"
          error={errors.email?.message}
          {...register('email')}
        />
        <div>
          <TextField
            label="Password"
            type="password"
            autoComplete="current-password"
            error={errors.password?.message}
            {...register('password')}
          />
          <Link to="/forgot-password" className="mt-2 inline-block text-sm text-brand underline">
            Forgot your password?
          </Link>
        </div>
        <Button type="submit" loading={isSubmitting} className="w-full">
          Sign in
        </Button>
      </form>
    </AuthLayout>
  )
}
